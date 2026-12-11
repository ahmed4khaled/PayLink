package com.paylink.paylink.fraud.domain;

import static com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus.BLOCKED;
import static com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus.CLEAR;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.VERIFIED;
import static com.paylink.paylink.fraud.domain.FraudPolicy.AmountBasis.PRINCIPAL;
import static com.paylink.paylink.fraud.domain.FraudPolicy.AmountBasis.TOTAL;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudDecision;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FraudPolicyTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AccountId PAYER = new AccountId(new UUID(0, 1));
    private static final UUID ATTEMPT_ID = new UUID(0, 2);
    private static final Instant ATTEMPT_TIME = Instant.parse("2026-12-08T22:00:00Z");
    private static final LocalDate CAIRO_DATE = LocalDate.of(2026, 12, 9);
    private static final Set<FraudDecision> APPROVED = Set.of(new Approved());
    private final FraudPolicy policy = new FraudPolicy(5, Duration.ofMinutes(10));

    @Test
    void rejectsBelowTheSingleMinimum() {
        assertEquals(Set.of(rejection("PAYMENT_BELOW_MINIMUM")), evaluate(basic("4.99", "0"), 1));
    }

    @Test
    void approvesExactlyTheSingleMinimum() {
        assertEquals(APPROVED, evaluate(basic("5.00", "0"), 1));
    }

    @Test
    void approvesWithinTheSingleRange() {
        assertEquals(APPROVED, evaluate(basic("350.00", "0"), 1));
    }

    @Test
    void approvesExactlyTheSingleMaximum() {
        assertEquals(APPROVED, evaluate(input(VERIFIED, CLEAR, "10000.00", "0", "0"), 1));
    }

    @Test
    void rejectsAboveTheSingleMaximum() {
        var context = input(VERIFIED, CLEAR, "10000.01", "0", "0");
        assertEquals(Set.of(rejection("PAYMENT_ABOVE_MAXIMUM")), evaluate(context, 1));
    }

    @Test
    void approvesExactlyTheBasicDailyLimit() {
        assertEquals(APPROVED, evaluate(basic("350", "4650"), 1));
    }

    @Test
    void approvesExactlyTheVerifiedDailyLimit() {
        assertEquals(APPROVED, evaluate(input(VERIFIED, CLEAR, "10000", "0", "20000"), 1));
    }

    @Test
    void rejectsAboveTheBasicDailyLimit() {
        assertEquals(Set.of(rejection("DAILY_LIMIT_EXCEEDED")), evaluate(basic("350", "4650.01"), 1));
    }

    @Test
    void rejectsAboveTheVerifiedDailyLimit() {
        var context = input(VERIFIED, CLEAR, "10000", "0", "20000.01");
        assertEquals(Set.of(rejection("DAILY_LIMIT_EXCEEDED")), evaluate(context, 1));
    }

    @Test
    void usesTheSuppliedLimitSnapshot() {
        var original = basic("350", "0");
        var limits = new LimitSnapshot(egp("400"), egp("1000"), egp("1200"));
        var context = new FraudContext(original.account(), original.attempt(), original.principal(), original.fee(),
                original.dailyExposure(), limits, original.businessDate());
        assertEquals(Set.of(rejection("PAYMENT_BELOW_MINIMUM")), evaluate(context, 1));
    }

    @Test
    void rejectsAnAlreadyBlockedAccount() {
        var context = input(BASIC, BLOCKED, "350", "0", "0");
        assertEquals(Set.of(rejection("ACCOUNT_BLOCKED")), evaluate(context, 1));
    }

    @Test
    void alreadyBlockedAccountDoesNotRequestAnotherVelocityBlock() {
        var context = input(BASIC, BLOCKED, "350", "2.50", "0");
        assertEquals(Set.of(rejection("ACCOUNT_BLOCKED")), policy.evaluate(context, PRINCIPAL, TOTAL, 6));
    }

    @Test
    void alreadyBlockedAccountPreservesMonetaryRejectionsWithoutAnotherVelocityBlock() {
        var context = input(VERIFIED, BLOCKED, "10000.01", "2.50", "25000");
        assertEquals(Set.of(rejection("ACCOUNT_BLOCKED"), rejection("PAYMENT_ABOVE_MAXIMUM"),
                rejection("DAILY_LIMIT_EXCEEDED")), policy.evaluate(context, PRINCIPAL, TOTAL, 6));
    }

    @Test
    void approvesAtFiveSuppliedQualifyingAttempts() {
        assertEquals(APPROVED, evaluate(basic("350", "0"), 5));
    }

    @Test
    void sixthQualifyingAttemptRequestsTenMinutesFromTheAttemptInstant() {
        assertEquals(Set.of(velocityRejection()), evaluate(basic("350", "0"), 6));
    }

    @Test
    void simultaneousViolationsPreserveEachReasonAndTheBlockRequestWithoutOrdering() {
        var context = input(VERIFIED, CLEAR, "10000.01", "0", "25000");
        assertEquals(Set.of(rejection("PAYMENT_ABOVE_MAXIMUM"), rejection("DAILY_LIMIT_EXCEEDED"),
                velocityRejection()), evaluate(context, 6));
    }

    @Test
    void identicalInputsYieldIdenticalDecisionSets() {
        var context = basic("350", "0");
        var first = evaluate(context, 6);
        assertEquals(Set.of(velocityRejection()), first);
        assertEquals(first, new FraudPolicy(5, Duration.ofMinutes(10)).evaluate(context, PRINCIPAL, PRINCIPAL, 6));
    }

    @Test
    void comparesEqualNumericAmountsWithDifferentDecimalScales() {
        assertEquals(APPROVED, evaluate(basic("5", "4995.0"), 1));
        assertEquals(APPROVED, evaluate(input(VERIFIED, CLEAR, "10000", "0.00", "0"), 1));
    }

    @Test
    void appliesTheExplicitSingleAmountBasisWithoutSelectingADefault() {
        var context = input(BASIC, CLEAR, "4", "1", "0");
        assertEquals(Set.of(rejection("PAYMENT_BELOW_MINIMUM")), policy.evaluate(context, PRINCIPAL, TOTAL, 1));
        assertEquals(APPROVED, policy.evaluate(context, TOTAL, TOTAL, 1));
    }

    @Test
    void appliesTheExplicitDailyAmountBasisWithoutSelectingADefault() {
        var context = input(BASIC, CLEAR, "5", "0.50", "4995");
        assertEquals(APPROVED, policy.evaluate(context, PRINCIPAL, PRINCIPAL, 1));
        assertEquals(Set.of(rejection("DAILY_LIMIT_EXCEEDED")), policy.evaluate(context, PRINCIPAL, TOTAL, 1));
    }

    @Test
    void requiresTheCurrentAttemptBusinessDateAtCairoMidnight() {
        var original = basic("5", "4995");
        var previousDate = CAIRO_DATE.minusDays(1);
        var before = new AttemptSnapshot(ATTEMPT_ID, PAYER, ATTEMPT_TIME.minusNanos(1));
        var matching = new FraudContext(original.account(), before, original.principal(), original.fee(),
                original.dailyExposure(), original.limits(), previousDate);
        var mismatched = new FraudContext(original.account(), original.attempt(), original.principal(), original.fee(),
                original.dailyExposure(), original.limits(), previousDate);

        assertEquals(APPROVED, evaluate(matching, 1));
        assertEquals(APPROVED, evaluate(original, 1));
        assertThrows(IllegalArgumentException.class, () -> evaluate(mismatched, 1));
    }

    @Test
    void rejectsANegativeQualifyingCount() {
        assertThrows(IllegalArgumentException.class, () -> evaluate(basic("350", "0"), -1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "5.001", "10000000000000000.00"})
    void contractRejectsInvalidPrincipalBeforeEvaluation(String principal) {
        assertThrows(IllegalArgumentException.class, () -> basic(principal, "0"));
    }

    @Test
    void contractRejectsNegativeFeeExposureAndNonEgpBeforeEvaluation() {
        var original = basic("350", "0");
        var usd = new Money(new BigDecimal("350"), Currency.getInstance("USD"));
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> input(BASIC, CLEAR, "350", "-0.01", "0")),
                () -> assertThrows(IllegalArgumentException.class, () -> basic("350", "-0.01")),
                () -> assertThrows(IllegalArgumentException.class, () -> new FraudContext(original.account(),
                        original.attempt(), usd, original.fee(), original.dailyExposure(), original.limits(),
                        original.businessDate())));
    }

    private Set<FraudDecision> evaluate(FraudContext context, int qualifyingAttempts) {
        return policy.evaluate(context, PRINCIPAL, PRINCIPAL, qualifyingAttempts);
    }

    private static FraudContext basic(String principal, String exposure) {
        return input(BASIC, CLEAR, principal, "0", exposure);
    }

    private static FraudContext input(VerificationLevel level, AdmissionBlockStatus status,
            String principal, String fee, String exposure) {
        var view = new AccountView(PAYER, AccountRole.CUSTOMER, level, Optional.empty());
        var account = new AccountSnapshot(view, status);
        var attempt = new AttemptSnapshot(ATTEMPT_ID, PAYER, ATTEMPT_TIME);
        var limits = new LimitSnapshot(egp("5.00"), egp("10000.00"), egp(level == BASIC ? "5000.00" : "30000.00"));
        return new FraudContext(account, attempt, egp(principal), egp(fee), egp(exposure), limits, CAIRO_DATE);
    }

    private static Rejected rejection(String reason) {
        return new Rejected(reason, Optional.empty());
    }

    private static Rejected velocityRejection() {
        return new Rejected("VELOCITY_LIMIT_EXCEEDED", Optional.of(Instant.parse("2026-12-08T22:10:00Z")));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
