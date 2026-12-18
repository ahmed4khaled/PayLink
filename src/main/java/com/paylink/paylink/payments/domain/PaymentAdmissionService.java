package com.paylink.paylink.payments.domain;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountVelocityBlockPort;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort.VelocityBlockCommand;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates the atomic admission transaction. Provider dispatch is deliberately downstream. */
@Service
class PaymentAdmissionService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Cairo");
    private static final Set<String> CUSTOMER_SAFE_RESULT_CODES = Set.of(
            "INSUFFICIENT_FUNDS", "DAILY_LIMIT_EXCEEDED", "PAYMENT_BELOW_MINIMUM",
            "PAYMENT_ABOVE_MAXIMUM", "VELOCITY_LIMIT_EXCEEDED", "BILLER_DECLINED", "BILLER_TIMEOUT",
            "BILL_AMOUNT_EXCEEDED");

    private final PersistentPaymentAdmission admission;
    private final PaymentStatusHistoryRepository history;
    private final DailyExposureService exposure;
    private final FraudPort fraud;
    private final LimitConfigurationPort limitConfiguration;
    private final AccountVelocityBlockPort blocks;
    private final WalletPort wallet;
    private final AuditPort audit;
    private final Clock clock;

    PaymentAdmissionService(PersistentPaymentAdmission admission, PaymentStatusHistoryRepository history,
            DailyExposureService exposure, FraudPort fraud,
            LimitConfigurationPort limitConfiguration, AccountVelocityBlockPort blocks, WalletPort wallet,
            AuditPort audit, Clock clock) {
        this.admission = admission;
        this.history = history;
        this.exposure = exposure;
        this.fraud = fraud;
        this.limitConfiguration = limitConfiguration;
        this.blocks = blocks;
        this.wallet = wallet;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRED, isolation = Isolation.READ_COMMITTED)
    public PayResult admit(PayCommand command, ActorContext actor) {
        var prepared = admission.prepare(command, actor);
        if (prepared instanceof PersistentPaymentAdmission.ReplayedAdmission replay) {
            return new PayResult(view(replay.payment(), replay.quote()), PayDisposition.REPLAYED);
        }
        var created = (PersistentPaymentAdmission.CreatedAdmission) prepared;
        var payment = created.payment();
        var quote = created.quote();
        var payer = (Authenticated) actor;
        var attempt = fraud.recordAttempt(new AttemptContext(payer.accountId(), new PaymentId(payment.id()),
                created.admittedAt()));
        var admissionDate = LocalDate.ofInstant(created.admittedAt(), BUSINESS_ZONE);
        var currentExposure = exposure.dailyExposure(payer.accountId().value(), admissionDate);
        var limits = limitConfiguration.limitsFor(created.accountSnapshot().account().verificationLevel());
        var decision = fraud.evaluate(new FraudContext(created.accountSnapshot(), attempt, quote.principal(),
                quote.fee(), currentExposure, limits, admissionDate));
        if (decision instanceof FraudPort.Rejected rejected) {
            rejected.requestedBlockUntil().ifPresent(until -> blocks.createVelocityBlock(new VelocityBlockCommand(
                    payer.accountId(), new PaymentId(payment.id()), attempt.attemptedAt(), until, payer)));
            return reject(payment, quote, payer, rejected.reasonCode(), attempt.attemptedAt());
        }

        var hold = wallet.hold(new HoldCommand(payer.accountId(),
                created.accountSnapshot().account().personalWalletId().orElseThrow(), new PaymentId(payment.id()),
                quote.billerCode(), quote.principal(), quote.fee(),
                new OperationKey("payment:" + payment.id() + ":hold"), payer));
        if (hold instanceof WalletPort.InsufficientFunds) {
            return reject(payment, quote, payer, "INSUFFICIENT_FUNDS", attempt.attemptedAt());
        }
        var terminalAt = clock.instant();
        payment.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
        history.insert(new PaymentStatusHistoryEntity(payment.id(), 2, PaymentStatus.INITIATED,
                PaymentStatus.FUNDS_HELD, "PAYMENT_ADMITTED", null, terminalAt));
        lifecycleAudit(payment, payer, "PAYMENT_ADMITTED", terminalAt);
        return new PayResult(view(payment, quote), PayDisposition.CREATED);
    }

    private PayResult reject(PaymentEntity payment, PaymentQuoteEntity quote, Authenticated payer,
            String reason, java.time.Instant at) {
        payment.transitionTo(PaymentStatus.REJECTED, reason, null);
        history.insert(new PaymentStatusHistoryEntity(payment.id(), 2, PaymentStatus.INITIATED,
                PaymentStatus.REJECTED, reason, null, at));
        lifecycleAudit(payment, payer, "PAYMENT_REJECTED_" + reason, at);
        return new PayResult(view(payment, quote), PayDisposition.CREATED);
    }

    private void lifecycleAudit(PaymentEntity payment, Authenticated payer, String reason, java.time.Instant at) {
        var factId = UUID.nameUUIDFromBytes(("payment-admission:" + payment.id() + ":" + reason)
                .getBytes(StandardCharsets.UTF_8));
        audit.append(new AuditFact(factId, payer, "PAYMENT_ADMISSION", reason, at,
                "PAYMENT", payment.id().toString(), Optional.empty()));
    }

    static PaymentView view(PaymentEntity payment, PaymentQuoteEntity quote) {
        var resultCode = Optional.ofNullable(payment.resultCode()).filter(CUSTOMER_SAFE_RESULT_CODES::contains);
        var receiptReference = payment.status() == PaymentStatus.COMPLETED
                ? Optional.ofNullable(payment.receiptReference()) : Optional.<String>empty();
        return new PaymentView(new PaymentUseCases.PaymentReference(payment.publicReference()),
                PaymentState.valueOf(payment.status().name()), quote.principal(), quote.fee(), quote.total(),
                resultCode, receiptReference);
    }
}
