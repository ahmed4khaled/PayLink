package com.paylink.paylink.payments.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.application.AccountBlockManagementService;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;

/** Local idempotency slice for an accepted customer quote and synchronous confirmation. */
final class PaymentApplication implements PaymentUseCases {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Cairo");
    private final PaymentStateMachine states = new PaymentStateMachine();
    private final AcceptedQuotes quotes;
    private final Payments payments;
    private final AccountPort accounts;
    private final AccountBlockManagementService accountBlocks;
    private final FraudPort fraud;
    private final WalletPort wallet;
    private final BillerAdapter biller;
    private final AuditPort audit;
    private final Clock clock;
    private final LimitSnapshot limits;
    private final Money dailyExposure;

    PaymentApplication(AcceptedQuotes quotes, Payments payments, AccountPort accounts,
            AccountBlockManagementService accountBlocks, FraudPort fraud,
            WalletPort wallet, BillerAdapter biller, AuditPort audit, Clock clock,
            LimitSnapshot limits, Money dailyExposure) {
        this.quotes = quotes;
        this.payments = payments;
        this.accounts = accounts;
        this.accountBlocks = accountBlocks;
        this.fraud = fraud;
        this.wallet = wallet;
        this.biller = biller;
        this.audit = audit;
        this.clock = clock;
        this.limits = limits;
        this.dailyExposure = dailyExposure;
    }

    @Override
    public PaymentView pay(PayCommand command, ActorContext actor) {
        if (!(actor instanceof Authenticated payer) || payer.role() != AccountRole.CUSTOMER) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        var replay = resolveReplay(payer.accountId(), command);
        if (replay.isPresent()) {
            return replay.get();
        }

        var quote = quotes.find(command.quoteId()).orElseThrow(() -> new PaymentFailure(Error.NOT_FOUND));
        if (!quote.owner().equals(payer.accountId())) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        if (!quote.billerCode().equals(biller.code())) {
            throw new IllegalStateException("Biller adapter does not match the accepted quote");
        }

        var account = accounts.lockForAdmission(payer.accountId());
        var lockedReplay = resolveReplay(payer.accountId(), command);
        if (lockedReplay.isPresent()) {
            return lockedReplay.get();
        }
        if (account.blockStatus() == AdmissionBlockStatus.BLOCKED) {
            return rejectBlocked(quote, command.idempotencyKey());
        }
        var now = clock.instant();
        if (!now.isBefore(quote.offer().expiresAt())) {
            throw new PaymentFailure(Error.QUOTE_EXPIRED);
        }
        var walletId = account.account().personalWalletId()
                .orElseThrow(() -> new PaymentFailure(Error.PAYER_WALLET_MISSING));
        var paymentId = new PaymentId(UUID.randomUUID());
        var identity = new PaymentIdentity(paymentId, command.idempotencyKey(), quote);
        var status = states.initialStatus();
        save(identity, status, Optional.empty(), Optional.empty());

        var attempt = fraud.recordAttempt(new AttemptContext(payer.accountId(), paymentId, now));
        var offer = quote.offer();
        var decision = fraud.evaluate(new FraudContext(account, attempt, offer.principal(), offer.fee(),
                dailyExposure, limits, LocalDate.ofInstant(now, BUSINESS_ZONE)));
        if (decision instanceof FraudPort.Rejected rejected) {
            rejected.requestedBlockUntil().ifPresent(expiresAt -> accountBlocks.createVelocityBlock(
                    payer.accountId().value(), attempt.attemptedAt(), expiresAt, paymentId.value(), payer));
            return reject(identity, status, rejected.reasonCode());
        }
        var hold = wallet.hold(new HoldCommand(payer.accountId(), walletId, paymentId, quote.billerCode(),
                offer.principal(), offer.fee(), operationKey(paymentId, "hold"), payer));
        if (!(hold instanceof Held held)) {
            return reject(identity, status, "INSUFFICIENT_FUNDS");
        }
        status = states.transition(status, PaymentStatus.FUNDS_HELD);
        recordMovement(paymentId, held.movement(), payer, "HOLD", "PAYMENT_ADMITTED", clock.instant());
        save(identity, status, Optional.empty(), Optional.empty());

        status = states.transition(status, PaymentStatus.SENT_TO_BILLER);
        var sent = save(identity, status, Optional.empty(), Optional.empty());
        var correlation = new ProviderCorrelation(sent.reference().value());
        var result = biller.submit(new BillerRequest(correlation, quote.providerServiceCode(),
                quote.subscriberFields(), offer.principal(), quote.providerEvidence()));
        if (!correlation.equals(result.correlation())) {
            throw new IllegalStateException("Provider response does not match the payment reference");
        }
        if (result.kind() != ResultKind.CONFIRMED) {
            throw new UnsupportedOperationException("AH-004A supports only confirmed provider outcomes");
        }

        var capture = wallet.capture(new CaptureCommand(paymentId, held.holdId(),
                operationKey(paymentId, "capture"), payer));
        recordMovement(paymentId, capture, payer, "CAPTURE", result.reasonCode(), clock.instant());
        status = states.transition(status, PaymentStatus.COMPLETED);
        return save(identity, status, Optional.of(result.reasonCode()), result.receiptReference());
    }

    private Optional<PaymentView> resolveReplay(AccountId payerId, PayCommand command) {
        return payments.find(payerId, command.idempotencyKey()).map(saved -> {
            if (!saved.identity().quote().offer().quoteId().equals(command.quoteId())) {
                throw new PaymentFailure(Error.IDEMPOTENCY_CONFLICT);
            }
            return saved.view();
        });
    }

    private PaymentView reject(PaymentIdentity identity, PaymentStatus current, String reason) {
        return save(identity, states.transition(current, PaymentStatus.REJECTED), Optional.of(reason),
                Optional.empty());
    }

    private PaymentView rejectBlocked(AcceptedQuote quote, String idempotencyKey) {
        var identity = new PaymentIdentity(new PaymentId(UUID.randomUUID()), idempotencyKey, quote);
        return reject(identity, states.initialStatus(), "ACCOUNT_BLOCKED");
    }

    private PaymentView save(PaymentIdentity identity, PaymentStatus status, Optional<String> reason,
            Optional<String> receipt) {
        var offer = identity.quote().offer();
        var view = new PaymentView(new PaymentReference(identity.id().value().toString()),
                PaymentState.valueOf(status.name()), offer.principal(), offer.fee(), offer.total(), reason, receipt);
        payments.save(new SavedPayment(identity, view));
        return view;
    }

    private void recordMovement(PaymentId id, MovementRef movement, Authenticated payer, String action,
            String reason, Instant now) {
        audit.append(new AuditFact(movement.value(), payer, action, reason, now, "PAYMENT",
                id.value().toString(), Optional.of(movement.value())));
    }

    private OperationKey operationKey(PaymentId id, String operation) {
        return new OperationKey("payment:" + id.value() + ":" + operation);
    }

    @Override
    public QuoteView inquire(InquiryCommand command, ActorContext actor) {
        throw new UnsupportedOperationException("AH-004A uses previously accepted quotes");
    }

    @Override
    public PaymentView get(PaymentReference reference, ActorContext actor) {
        throw new UnsupportedOperationException("AH-004A does not expose payment lookup");
    }

    @Override
    public OutcomeResult applyOutcome(OutcomeEvidence evidence) {
        throw new UnsupportedOperationException("AH-004A does not apply deferred provider outcomes");
    }

    interface AcceptedQuotes {
        Optional<AcceptedQuote> find(QuoteId id);
    }

    interface Payments {
        Optional<SavedPayment> find(AccountId payerId, String idempotencyKey);

        void save(SavedPayment payment);
    }

    record PaymentIdentity(PaymentId id, String idempotencyKey, AcceptedQuote quote) {
    }

    record SavedPayment(PaymentIdentity identity, PaymentView view) {
    }

    record AcceptedQuote(AccountId owner, OfferedQuote offer, String billerCode, String providerServiceCode,
            Map<String, String> subscriberFields, ProviderEvidence providerEvidence) {
        AcceptedQuote {
            subscriberFields = ContractValues.subscriberFields(subscriberFields);
        }
    }
}
