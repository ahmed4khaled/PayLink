package com.paylink.paylink.fraud.domain;

import static com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus.BLOCKED;
import static com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus.CLEAR;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.VERIFIED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.fraud.configuration.FraudProperties;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FraudServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Instant CURRENT = Instant.parse("2026-12-09T10:15:30.123456789Z");
    private static final Instant NORMALIZED = Instant.parse("2026-12-09T10:15:30.123456Z");
    private static final AccountId PAYER = new AccountId(UUID.fromString("00000000-0000-0000-0000-000000000001"));

    private final PaymentAttemptRepository attempts = mock(PaymentAttemptRepository.class);
    private FraudService service;

    @BeforeEach
    void setUp() {
        var properties = properties(5, Duration.ofSeconds(60), Duration.ofMinutes(10));
        service = new FraudService(attempts, new FraudPolicy(5, Duration.ofMinutes(10)), properties);
    }

    @Test
    void usesConfiguredWindowAndCountsCurrentUpperBoundaryOnce() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(5L);

        var decision = service.evaluate(context(CLEAR, "100.00", "2.50", "0.00", limits("5000.00")));

        assertEquals(new com.paylink.paylink.fraud.api.FraudPort.Approved(), decision);
        verify(attempts).countInWindow(PAYER.value(), NORMALIZED.minusSeconds(60), NORMALIZED);
    }

    @Test
    void sixthAttemptRequestsConfiguredExpiryFromNormalizedAdmissionTime() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(6L);

        var decision = service.evaluate(context(CLEAR, "100.00", "2.50", "0.00", limits("5000.00")));

        assertEquals(new Rejected("VELOCITY_LIMIT_EXCEEDED", Optional.of(NORMALIZED.plusSeconds(600))), decision);
    }

    @Test
    void consumesConfiguredFractionalWindowThresholdAndBlockDuration() {
        var configuredWindow = Duration.ofMillis(37_500);
        var configuredBlock = Duration.ofSeconds(90);
        var configuredProperties = properties(2, configuredWindow, configuredBlock);
        var configuredService = new FraudService(attempts,
                new FraudPolicy(2, configuredBlock), configuredProperties);
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(3L);

        var decision = configuredService.evaluate(context(CLEAR, "100.00", "2.50", "0.00", limits("5000.00")));

        assertEquals(new Rejected("VELOCITY_LIMIT_EXCEEDED", Optional.of(NORMALIZED.plus(configuredBlock))),
                decision);
        verify(attempts).countInWindow(PAYER.value(), NORMALIZED.minus(configuredWindow), NORMALIZED);
    }

    @Test
    void velocityHasPriorityOverMonetaryFailuresAndRetainsItsBlockRequest() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(6L);
        var context = context(CLEAR, "4.00", "10000.00", "4999.00", limits("5000.00"));

        var decision = service.evaluate(context);

        assertEquals(new Rejected("VELOCITY_LIMIT_EXCEEDED", Optional.of(NORMALIZED.plusSeconds(600))), decision);
    }

    @Test
    void activeBlockWinsAndSuppressesNewVelocityRequest() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(6L);

        var decision = service.evaluate(context(BLOCKED, "4.00", "10000.00", "6000.00", limits("5000.00")));

        assertEquals(new Rejected("ACCOUNT_BLOCKED", Optional.empty()), decision);
    }

    @Test
    void principalDrivesSingleLimitAndPrincipalPlusFeeDrivesDailyExposure() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(1L);

        var decision = service.evaluate(context(CLEAR, "100.00", "10.00", "4995.00", limits("5000.00")));

        assertEquals(new Rejected("DAILY_LIMIT_EXCEEDED", Optional.empty()), decision);
    }

    @Test
    void feeDoesNotIncreaseTheSinglePaymentAmount() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(1L);

        var decision = service.evaluate(context(CLEAR, VERIFIED, "9999.00", "2.00", "0.00",
                limits("30000.00")));

        assertEquals(new com.paylink.paylink.fraud.api.FraudPort.Approved(), decision);
    }

    @Test
    void selectsVerifiedDailyLimitFromConfiguredProperties() {
        when(attempts.countInWindow(eq(PAYER.value()), any(), eq(NORMALIZED))).thenReturn(1L);
        var verifiedContext = context(CLEAR, VERIFIED, "100.00", "1.00", "29999.00", limits("30000.00"));

        var decision = service.evaluate(verifiedContext);

        assertEquals(new Rejected("DAILY_LIMIT_EXCEEDED", Optional.empty()), decision);
    }

    @Test
    void refusesLimitsThatConflictWithConfiguredVerificationLevel() {
        var conflicting = context(CLEAR, "100.00", "2.50", "0.00", limits("6000.00"));

        assertThrows(IllegalArgumentException.class, () -> service.evaluate(conflicting));
    }

    @Test
    void recordAttemptReturnsAndPersistsOneNormalizedSnapshot() {
        var payment = new PaymentId(UUID.fromString("00000000-0000-0000-0000-000000000002"));
        var returned = service.recordAttempt(new AttemptContext(PAYER, payment, CURRENT));
        var inserted = ArgumentCaptor.forClass(PaymentAttemptEntity.class);
        verify(attempts).insert(inserted.capture());
        assertEquals(returned.attemptId(), inserted.getValue().id());
        assertEquals(PAYER.value(), inserted.getValue().payerAccountId());
        assertEquals(payment.value(), inserted.getValue().paymentId());
        assertEquals(NORMALIZED, returned.attemptedAt());
    }

    private static FraudContext context(AdmissionBlockStatus blockStatus,
            String principal, String fee, String exposure, LimitSnapshot limits) {
        return context(blockStatus, BASIC, principal, fee, exposure, limits);
    }

    private static FraudContext context(AdmissionBlockStatus blockStatus, VerificationLevel level,
            String principal, String fee,
            String exposure, LimitSnapshot limits) {
        var account = new AccountSnapshot(
                new AccountView(PAYER, AccountRole.CUSTOMER, level, Optional.empty()), blockStatus);
        var attempt = new AttemptSnapshot(UUID.fromString("00000000-0000-0000-0000-000000000003"), PAYER, CURRENT);
        return new FraudContext(account, attempt, egp(principal), egp(fee), egp(exposure), limits,
                LocalDate.of(2026, 12, 9));
    }

    private static FraudProperties properties(int threshold, Duration window, Duration block) {
        return new FraudProperties(new BigDecimal("5000.00"), new BigDecimal("30000.00"),
                new BigDecimal("5.00"), new BigDecimal("10000.00"), threshold, window, block);
    }

    private static LimitSnapshot limits(String daily) {
        return new LimitSnapshot(egp("5.00"), egp("10000.00"), egp(daily));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
