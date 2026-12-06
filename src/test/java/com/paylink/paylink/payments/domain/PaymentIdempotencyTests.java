package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.audit.api.AuditPort.AuditId;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.payments.domain.PaymentApplication.AcceptedQuote;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.InsufficientFunds;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import org.junit.jupiter.api.Test;

class PaymentIdempotencyTests {
    private static final Effects ONE_PAYMENT = new Effects(1, 1, 1, 1, 1, 1, 1, 1, 2);

    @Test
    void completesOnePayment() {
        var fixture = new Fixture();
        var result = fixture.pay();

        assertEquals(PaymentState.COMPLETED, result.state());
        assertEquals(egp("350.00"), result.principal());
        assertEquals(egp("2.50"), result.fee());
        assertEquals(egp("352.50"), result.total());
        assertEquals(Optional.of("PAID"), result.resultCode());
        assertEquals(Optional.of("receipt:" + result.reference().value()), result.receiptReference());
        assertEquals(List.of(result), List.copyOf(fixture.payments.values()));
        assertEquals(ONE_PAYMENT, fixture.effects());
        assertEquals(egp("647.50"), fixture.available);
        var order = inOrder(fixture.wallet, fixture.biller);
        order.verify(fixture.wallet).hold(any());
        order.verify(fixture.biller).submit(any());
        order.verify(fixture.wallet).capture(any());
    }

    @Test
    void identicalReplayReturnsOriginalResultAndChargesOnce() {
        var fixture = new Fixture();
        var first = fixture.pay();
        var replay = fixture.pay();

        assertAll("HC-01: identical payment replay",
                () -> assertEquals(first.reference(), replay.reference(), "same payment reference"),
                () -> assertEquals(PaymentState.COMPLETED, first.state(), "original payment completed"),
                () -> assertEquals(first, replay, "same recorded successful result"),
                () -> assertEquals(ONE_PAYMENT, fixture.effects(), "one logical payment and one set of effects"),
                () -> assertEquals(egp("647.50"), fixture.available, "reserve the total once"));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }

    private record Effects(long payments, long attempts, long evaluations, long holds, long submissions,
            long captures, long holdAudits, long captureAudits, long allAudits) {
    }

    private static final class Fixture {
        private final AccountPort accounts = mock(AccountPort.class);
        private final FraudPort fraud = mock(FraudPort.class);
        private final WalletPort wallet = mock(WalletPort.class);
        private final BillerAdapter biller = mock(BillerAdapter.class);
        private final Map<PaymentId, PaymentView> payments = new HashMap<>();
        private final List<AuditFact> audits = new ArrayList<>();
        private final Authenticated payer = new Authenticated(new AccountId(UUID.randomUUID()),
                AccountRole.CUSTOMER, new CorrelationId(UUID.randomUUID()));
        private final PayCommand command = new PayCommand(new QuoteId(UUID.randomUUID()), "hc-01-key");
        private final PaymentUseCases application;
        private Money available = egp("1000.00");

        Fixture() {
            var now = Instant.parse("2026-12-06T12:00:00Z");
            var walletId = new WalletId(UUID.randomUUID());
            var offer = new OfferedQuote(command.quoteId(), new ServiceId(UUID.randomUUID()),
                    egp("350.00"), egp("2.50"), egp("352.50"), now.plusSeconds(300));
            var quote = new AcceptedQuote(payer.accountId(), offer, "ELECTROCO", "ELECTRICITY",
                    Map.of("meter", "123456"), new ProviderEvidence("inquiry-123"));
            when(accounts.lockForAdmission(payer.accountId())).thenReturn(new AccountSnapshot(
                    new AccountView(payer.accountId(), payer.role(), VerificationLevel.BASIC, Optional.of(walletId)),
                    AdmissionBlockStatus.CLEAR));
            when(fraud.recordAttempt(any())).thenAnswer(call -> {
                AttemptContext attempt = call.getArgument(0);
                return new AttemptSnapshot(UUID.randomUUID(), attempt.payerId(), attempt.attemptedAt());
            });
            when(fraud.evaluate(any())).thenReturn(new Approved());
            when(wallet.hold(any())).thenAnswer(call -> hold(call.getArgument(0)));
            when(wallet.capture(any())).thenAnswer(call -> new MovementRef(UUID.randomUUID()));
            when(biller.code()).thenReturn("ELECTROCO");
            when(biller.submit(any())).thenAnswer(call -> {
                BillerRequest request = call.getArgument(0);
                return new BillerResult(request.correlation(), ResultKind.CONFIRMED,
                        Optional.of(new ProviderEvidence("confirmation:" + request.correlation().value())), "PAID",
                        Optional.of("receipt:" + request.correlation().value()));
            });
            application = new PaymentApplication(
                    id -> id.equals(offer.quoteId()) ? Optional.of(quote) : Optional.empty(),
                    (id, acceptedQuote, view) -> payments.put(id, view),
                    accounts, fraud, wallet, biller, fact -> {
                        audits.add(fact);
                        return new AuditId(fact.factId());
                    }, Clock.fixed(now, ZoneOffset.UTC),
                    new LimitSnapshot(egp("5.00"), egp("10000.00"), egp("5000.00")), egp("0.00"));
        }

        private WalletPort.HoldResult hold(HoldCommand command) {
            var total = command.principal().add(command.fee());
            if (available.amount().compareTo(total.amount()) < 0) {
                return new InsufficientFunds();
            }
            available = available.subtract(total);
            var movementId = UUID.randomUUID();
            return new Held(new HoldId(movementId), new MovementRef(movementId));
        }

        private PaymentView pay() {
            return application.pay(command, payer);
        }

        private Effects effects() {
            return new Effects(payments.size(), callsTo(fraud, "recordAttempt"), callsTo(fraud, "evaluate"),
                    callsTo(wallet, "hold"), callsTo(biller, "submit"), callsTo(wallet, "capture"),
                    audits.stream().filter(fact -> fact.action().equals("HOLD")).count(),
                    audits.stream().filter(fact -> fact.action().equals("CAPTURE")).count(), audits.size());
        }

        private long callsTo(Object port, String method) {
            return mockingDetails(port).getInvocations().stream()
                    .filter(call -> call.getMethod().getName().equals(method))
                    .count();
        }
    }
}
