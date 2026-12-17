package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PaymentLookupServiceTests {
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final PaymentQuoteRepository quotes = mock(PaymentQuoteRepository.class);
    private final AccountPort accounts = mock(AccountPort.class);
    private final PaymentLookupService service = new PaymentLookupService(payments, quotes, accounts);
    private final UUID payer = UUID.randomUUID();
    private final UUID quoteId = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private PaymentEntity payment;
    private PaymentQuoteEntity quote;

    @BeforeEach
    void setUp() {
        payment = new PaymentEntity(paymentId, "PAY-123", payer, UUID.randomUUID(), quoteId, UUID.randomUUID(),
                "key", Instant.parse("2026-12-01T00:00:00Z"));
        quote = new PaymentQuoteEntity(quoteId, payer, UUID.randomUUID(), payment.billerId(), "biller", "service",
                Map.of("privateSubscriber", "not-returned"), egp("10.25"), egp("1.50"), egp("11.75"),
                LocalDate.of(2026, 12, 1), "pricing-private", "inquiry-private",
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-01T00:05:00Z"));
        when(payments.findByPublicReference("PAY-123")).thenReturn(Optional.of(payment));
        when(quotes.findByIdAndPayerAccountId(quoteId, payer)).thenReturn(Optional.of(quote));
    }

    @Test
    void customerAndAgentOwnersCanReadExactAcceptedQuote() {
        for (var role : new AccountRole[] {AccountRole.CUSTOMER, AccountRole.AGENT}) {
            var actor = actor(payer, role);
            when(accounts.get(new AccountId(payer))).thenReturn(account(payer, role));
            var view = service.get(new PaymentReference("PAY-123"), actor);
            assertEquals(PaymentState.INITIATED, view.state());
            assertEquals(egp("10.25"), view.principal());
            assertEquals(egp("1.50"), view.fee());
            assertEquals(egp("11.75"), view.total());
        }
    }

    @Test
    void missingAndForeignPaymentsHaveSameNotFoundError() {
        when(accounts.get(new AccountId(payer))).thenReturn(account(payer, AccountRole.CUSTOMER));
        var foreign = new PaymentEntity(paymentId, "PAY-FOREIGN", UUID.randomUUID(), UUID.randomUUID(), quoteId,
                payment.billerId(), "key", Instant.now());
        when(payments.findByPublicReference("PAY-FOREIGN")).thenReturn(Optional.of(foreign));
        var missing = assertThrows(PaymentFailure.class,
                () -> service.get(new PaymentReference("PAY-MISSING"), actor(payer, AccountRole.CUSTOMER)));
        var other = assertThrows(PaymentFailure.class,
                () -> service.get(new PaymentReference("PAY-FOREIGN"), actor(payer, AccountRole.CUSTOMER)));
        assertEquals(Error.NOT_FOUND, missing.error());
        assertEquals(missing.error(), other.error());
    }

    @Test
    void rejectsUnsupportedAndMismatchedActors() {
        when(accounts.get(new AccountId(payer))).thenReturn(account(payer, AccountRole.CUSTOMER));
        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class,
                () -> service.get(new PaymentReference("PAY-123"), null)).error());
        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class,
                () -> service.get(new PaymentReference("PAY-123"), actor(payer, AccountRole.ADMIN))).error());
        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class,
                () -> service.get(new PaymentReference("PAY-123"), actor(payer, AccountRole.AGENT))).error());
    }

    @Test
    void mapsEveryPersistedStateAndOnlyExposesSafeResultsAndCompletedReceipt() {
        when(accounts.get(new AccountId(payer))).thenReturn(account(payer, AccountRole.CUSTOMER));
        for (var state : PaymentStatus.values()) {
            ReflectionTestUtils.setField(payment, "status", state);
            ReflectionTestUtils.setField(payment, "resultCode", "provider-secret-detail");
            ReflectionTestUtils.setField(payment, "receiptReference", "safe-receipt");
            var view = service.get(new PaymentReference("PAY-123"), actor(payer, AccountRole.CUSTOMER));
            assertEquals(PaymentState.valueOf(state.name()), view.state());
            assertTrue(view.resultCode().isEmpty());
            assertEquals(state == PaymentStatus.COMPLETED, view.receiptReference().isPresent());
            assertFalse(view.toString().contains("privateSubscriber"));
            assertFalse(view.toString().contains("provider-secret-detail"));
        }
        ReflectionTestUtils.setField(payment, "status", PaymentStatus.FAILED);
        var safeCodes = Set.of("INSUFFICIENT_FUNDS", "DAILY_LIMIT_EXCEEDED", "PAYMENT_BELOW_MINIMUM",
                "PAYMENT_ABOVE_MAXIMUM", "VELOCITY_LIMIT_EXCEEDED", "BILLER_DECLINED", "BILLER_TIMEOUT");
        for (var code : safeCodes) {
            ReflectionTestUtils.setField(payment, "resultCode", code);
            assertEquals(Optional.of(code), service.get(new PaymentReference("PAY-123"),
                    actor(payer, AccountRole.CUSTOMER)).resultCode());
        }
    }

    @Test
    void accountBlocksDoNotParticipateInReadAuthorization() {
        when(accounts.get(new AccountId(payer))).thenReturn(account(payer, AccountRole.CUSTOMER));
        assertEquals(PaymentState.INITIATED, service.get(new PaymentReference("PAY-123"),
                actor(payer, AccountRole.CUSTOMER)).state());
    }

    private static AccountView account(UUID id, AccountRole role) {
        return new AccountView(new AccountId(id), role, VerificationLevel.BASIC, Optional.empty());
    }

    private static ActorContext.Authenticated actor(UUID id, AccountRole role) {
        return new ActorContext.Authenticated(new AccountId(id), role, new CorrelationId(UUID.randomUUID()));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }
}
