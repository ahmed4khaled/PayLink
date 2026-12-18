package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentAdmissionServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private final PersistentPaymentAdmission admission = mock(PersistentPaymentAdmission.class);
    private final PaymentStatusHistoryRepository history = mock(PaymentStatusHistoryRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final FraudPort fraud = mock(FraudPort.class);
    private final AccountVelocityBlockPort blocks = mock(AccountVelocityBlockPort.class);
    private final WalletPort wallet = mock(WalletPort.class);
    private final AuditPort audit = mock(AuditPort.class);
    private final AccountId payerId = new AccountId(UUID.randomUUID());
    private final WalletId walletId = new WalletId(UUID.randomUUID());
    private final Authenticated actor = new Authenticated(payerId, AccountRole.CUSTOMER,
            new CorrelationId(UUID.randomUUID()));
    private final UUID paymentId = UUID.randomUUID();
    private final PaymentQuoteEntity quote = new PaymentQuoteEntity(UUID.randomUUID(), payerId.value(),
            UUID.randomUUID(), UUID.randomUUID(), "ELECTROCO", "POWER", Map.of("meter", "123"),
            egp("100.00"), egp("2.00"), egp("102.00"), LocalDate.of(2026, 12, 16), "price-ref",
            "inquiry-ref", NOW.minusSeconds(10), NOW.plusSeconds(60));
    private final PaymentEntity payment = new PaymentEntity(paymentId, "PAY-" + paymentId, payerId.value(),
            walletId.value(), quote.id(), quote.billerId(), "key-1", NOW);
    private final AccountSnapshot account = new AccountSnapshot(new AccountView(payerId, AccountRole.CUSTOMER,
            AccountPort.VerificationLevel.BASIC, Optional.of(walletId)), AccountPort.AdmissionBlockStatus.CLEAR);
    private final FraudPort.AttemptSnapshot attempt = new FraudPort.AttemptSnapshot(UUID.randomUUID(), payerId, NOW);
    private final LimitConfigurationPort limits = mock(LimitConfigurationPort.class);
    private PaymentAdmissionService service;

    @BeforeEach
    void setUp() {
        when(limits.limitsFor(AccountPort.VerificationLevel.BASIC)).thenReturn(new LimitSnapshot(
                egp("5.00"), egp("10000.00"), egp("5000.00")));
        service = new PaymentAdmissionService(admission, history, new DailyExposureService(payments), fraud,
                limits, blocks, wallet, audit, Clock.fixed(NOW, ZoneId.of("UTC")));
    }

    @Test
    void successfulAdmissionHoldsExactPrincipalPlusFeeAndWritesFinalHistoryAndAudit() {
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.CreatedAdmission(
                PayDisposition.CREATED, payment, quote, account, NOW));
        when(fraud.recordAttempt(any())).thenReturn(attempt);
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.of(new BigDecimal("40.00")));
        when(fraud.evaluate(any())).thenReturn(new FraudPort.Approved());
        var movementId = UUID.randomUUID();
        var held = new WalletPort.Held(new WalletPort.HoldId(movementId),
                new WalletPort.MovementRef(movementId));
        when(wallet.hold(any())).thenReturn(held);

        var result = service.admit(command(quote.id()), actor);

        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, result.payment().state());
        assertEquals(PayDisposition.CREATED, result.disposition());
        verify(wallet).hold(org.mockito.ArgumentMatchers.argThat(command -> command.principal().equals(egp("100.00"))
                && command.fee().equals(egp("2.00")) && command.key().value().equals("payment:" + paymentId + ":hold")));
        verify(fraud).evaluate(org.mockito.ArgumentMatchers.argThat(context -> context.account().equals(account)
                && context.dailyExposure().equals(egp("40.00"))
                && context.businessDate().equals(LocalDate.ofInstant(NOW, ZoneId.of("Africa/Cairo")))
                && context.limits().dailyLimit().equals(egp("5000.00"))));
        verify(history).insert(org.mockito.ArgumentMatchers.argThat(entry -> entry.id().sequenceNo() == 2
                && entry.toStatus() == PaymentStatus.FUNDS_HELD));
        verify(audit).append(org.mockito.ArgumentMatchers.argThat(fact -> fact.action().equals("PAYMENT_ADMISSION")
                && fact.reasonCode().equals("PAYMENT_ADMITTED") && fact.movementId().isEmpty()));
        verify(blocks, never()).createVelocityBlock(any());
    }

    @Test
    void matchingReplayReturnsPersistedViewWithoutAdmissionEffects() {
        payment.transitionTo(PaymentStatus.REJECTED, "PAYMENT_ABOVE_MAXIMUM", null);
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.ReplayedAdmission(
                PayDisposition.REPLAYED, payment, quote));

        var result = service.admit(command(quote.id()), actor);

        assertEquals(PayDisposition.REPLAYED, result.disposition());
        assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
        assertEquals(Optional.of("PAYMENT_ABOVE_MAXIMUM"), result.payment().resultCode());
        assertEquals(Optional.empty(), result.payment().receiptReference());
        verifyNoInteractions(history, fraud, blocks, wallet, audit);
    }

    @Test
    void replayUsesSafeResultAllowlistAndCompletedOnlyReceiptVisibility() {
        var safeCodes = Set.of("INSUFFICIENT_FUNDS", "DAILY_LIMIT_EXCEEDED", "PAYMENT_BELOW_MINIMUM",
                "PAYMENT_ABOVE_MAXIMUM", "VELOCITY_LIMIT_EXCEEDED", "BILLER_DECLINED", "BILLER_TIMEOUT");
        for (var code : safeCodes) {
            var rejected = payment(code);
            rejected.transitionTo(PaymentStatus.REJECTED, code, null);
            when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.ReplayedAdmission(
                    PayDisposition.REPLAYED, rejected, quote));

            var view = service.admit(command(quote.id()), actor).payment();

            assertEquals(Optional.of(code), view.resultCode());
            assertEquals(Optional.empty(), view.receiptReference());
        }

        var completed = payment("completed-key");
        completed.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
        completed.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
        completed.transitionTo(PaymentStatus.COMPLETED, "PROVIDER_INTERNAL_SUCCESS", "SAFE-RECEIPT-42");
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.ReplayedAdmission(
                PayDisposition.REPLAYED, completed, quote));
        var completedView = service.admit(command(quote.id()), actor).payment();
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, completedView.state());
        assertEquals(new PaymentUseCases.PaymentReference(completed.publicReference()), completedView.reference());
        assertEquals(Optional.empty(), completedView.resultCode());
        assertEquals(Optional.of("SAFE-RECEIPT-42"), completedView.receiptReference());

        var unknown = payment("unknown-key");
        unknown.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
        unknown.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
        unknown.transitionTo(PaymentStatus.UNKNOWN, "PROVIDER_INTERNAL_TIMEOUT", null);
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.ReplayedAdmission(
                PayDisposition.REPLAYED, unknown, quote));
        var unknownView = service.admit(command(quote.id()), actor).payment();
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, unknownView.state());
        assertEquals(new PaymentUseCases.PaymentReference(unknown.publicReference()), unknownView.reference());
        assertEquals(Optional.empty(), unknownView.resultCode());
        assertEquals(Optional.empty(), unknownView.receiptReference());

        verifyNoInteractions(history, fraud, blocks, wallet, audit, payments);
    }

    @Test
    void fraudRejectionPersistsRejectedHistoryAndRequestedVelocityBlock() {
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.CreatedAdmission(
                PayDisposition.CREATED, payment, quote, account, NOW));
        when(fraud.recordAttempt(any())).thenReturn(attempt);
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(fraud.evaluate(any())).thenReturn(new FraudPort.Rejected("VELOCITY_LIMIT_EXCEEDED",
                Optional.of(NOW.plus(Duration.ofMinutes(10)))));

        var result = service.admit(command(quote.id()), actor);

        assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
        verify(blocks).createVelocityBlock(any());
        verify(history).insert(org.mockito.ArgumentMatchers.argThat(entry -> entry.toStatus() == PaymentStatus.REJECTED
                && entry.reasonCode().equals("VELOCITY_LIMIT_EXCEEDED")));
        verify(wallet, never()).hold(any());
    }

    @Test
    void insufficientFundsIsPersistedAsRejectionWithoutFinancialMovement() {
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.CreatedAdmission(
                PayDisposition.CREATED, payment, quote, account, NOW));
        when(fraud.recordAttempt(any())).thenReturn(attempt);
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(fraud.evaluate(any())).thenReturn(new FraudPort.Approved());
        when(wallet.hold(any())).thenReturn(new WalletPort.InsufficientFunds());

        var result = service.admit(command(quote.id()), actor);

        assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
        assertEquals(Optional.of("INSUFFICIENT_FUNDS"), result.payment().resultCode());
        verify(history).insert(org.mockito.ArgumentMatchers.argThat(entry -> entry.toStatus() == PaymentStatus.REJECTED
                && entry.reasonCode().equals("INSUFFICIENT_FUNDS")));
        verify(audit).append(any());
    }

    @Test
    void unexpectedWalletAndAuditFailuresPropagate() {
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.CreatedAdmission(
                PayDisposition.CREATED, payment, quote, account, NOW));
        when(fraud.recordAttempt(any())).thenReturn(attempt);
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(fraud.evaluate(any())).thenReturn(new FraudPort.Approved());
        when(wallet.hold(any())).thenThrow(new IllegalStateException("wallet failure"));

        assertThrows(IllegalStateException.class, () -> service.admit(command(quote.id()), actor));
    }

    @Test
    void idempotencyConflictPropagatesWithoutAdmissionEffects() {
        when(admission.prepare(any(), any())).thenThrow(new PaymentFailure(Error.IDEMPOTENCY_CONFLICT));

        var failure = assertThrows(PaymentFailure.class, () -> service.admit(command(quote.id()), actor));

        assertEquals(Error.IDEMPOTENCY_CONFLICT, failure.error());
        verifyNoInteractions(history, fraud, blocks, wallet, audit);
    }

    @Test
    void unexpectedPaymentAuditFailurePropagates() {
        when(admission.prepare(any(), any())).thenReturn(new PersistentPaymentAdmission.CreatedAdmission(
                PayDisposition.CREATED, payment, quote, account, NOW));
        when(fraud.recordAttempt(any())).thenReturn(attempt);
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(fraud.evaluate(any())).thenReturn(new FraudPort.Approved());
        var id = UUID.randomUUID();
        when(wallet.hold(any())).thenReturn(new WalletPort.Held(new WalletPort.HoldId(id),
                new WalletPort.MovementRef(id)));
        when(audit.append(any())).thenThrow(new IllegalStateException("audit failure"));

        assertThrows(IllegalStateException.class, () -> service.admit(command(quote.id()), actor));
    }

    private static PayCommand command(UUID quoteId) {
        return new PayCommand(new QuoteId(quoteId), "key-1");
    }

    private PaymentEntity payment(String key) {
        return new PaymentEntity(UUID.randomUUID(), "PAY-" + UUID.randomUUID(), payerId.value(), walletId.value(),
                quote.id(), quote.billerId(), key, NOW);
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
