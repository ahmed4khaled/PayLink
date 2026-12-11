package com.paylink.paylink.fees.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Optional;

import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;

class FeeRuleTests {
    private static final Currency EGP = Currency.getInstance("EGP");

    @Test
    void calculatesFixedElectricityAndWaterFees() {
        var rule = new FeeRule.Fixed(money("2.50"), "fixed-utility");

        assertMoney("2.50", rule.calculate(money("100.00")));
        assertMoney("2.50", rule.calculate(money("1.00")));
    }

    @Test
    void calculatesMobilePercentageAndMinimum() {
        var rule = new FeeRule.Percentage(new BigDecimal("0.015"), money("1.00"), "mobile");

        assertMoney("1.00", rule.calculate(money("50.00")));
        assertMoney("3.00", rule.calculate(money("200.00")));
    }

    @Test
    void appliesInclusiveInternetBoundaryAndHigherTier() {
        var rule = new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.00")),
                new FeeRule.Tier(Optional.empty(), money("4.00"))), "internet");

        assertMoney("2.00", rule.calculate(money("200.00")));
        assertMoney("4.00", rule.calculate(money("200.01")));
    }

    @Test
    void rejectsDuplicateTierUpperBounds() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.00")),
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("3.00"))), "duplicate-bounds"));
    }

    @Test
    void sortsNonAscendingTierBoundsBeforeCalculating() {
        var rule = new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("300.00")), money("3.00")),
                new FeeRule.Tier(Optional.of(new BigDecimal("100.00")), money("1.00")),
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.00")),
                new FeeRule.Tier(Optional.empty(), money("4.00"))), "unordered-bounds");

        assertMoney("3.00", rule.calculate(money("250.00")));
    }

    @Test
    void rejectsMultipleOpenEndedTiers() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.empty(), money("2.00")),
                new FeeRule.Tier(Optional.empty(), money("3.00"))), "multiple-open-tiers"));
    }

    @Test
    void sortsOpenEndedTierAfterBoundedTierWhenInputOrderIsReversed() {
        var rule = new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.empty(), money("4.00")),
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.00"))), "open-first");

        assertMoney("4.00", rule.calculate(money("200.01")));
    }

    @Test
    void rejectsEmptyTierCollection() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(), "empty-tiers"));
    }

    @Test
    void rejectsPrincipalAboveLastBoundedTierDuringCalculation() {
        var rule = new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.00"))), "bounded-only");

        var exception = assertThrows(IllegalStateException.class, () -> rule.calculate(money("200.01")));

        assertEquals("Fee tiers do not cover the principal", exception.getMessage());
    }

    @Test
    void rejectsNegativeTierFee() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("-0.01"))), "negative-tier-fee"));
    }

    @Test
    void rejectsZeroAndNegativeTierUpperBounds() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("0.00")), money("2.00"))), "zero-tier-bound"));
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("-1.00")), money("2.00"))), "negative-tier-bound"));
    }

    @Test
    void rejectsTierFeeWithMoreThanTwoDecimalPlaces() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("200.00")), money("2.001"))), "precise-tier-fee"));
    }

    @Test
    void rejectsTierUpperBoundAboveNumeric18Scale2Maximum() {
        assertThrows(IllegalArgumentException.class, () -> new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("10000000000000000.00")), money("2.00"))),
                "out-of-range-bound"));
    }

    @Test
    void acceptsTierUpperBoundAtNumeric18Scale2Maximum() {
        var rule = new FeeRule.Tiered(List.of(
                new FeeRule.Tier(Optional.of(new BigDecimal("9999999999999999.99")), money("2.00"))),
                "maximum-bound");

        assertMoney("2.00", rule.calculate(money("100.00")));
    }

    @Test
    void roundsCalculatedPercentageHalfUpToPiasterPrecision() {
        var rule = new FeeRule.Percentage(new BigDecimal("0.015"), money("0.00"), "mobile");

        assertMoney("1.01", rule.calculate(money("67.00")));
    }

    @Test
    void rejectsInvalidPrincipalCurrencySignAndPrecision() {
        var rule = new FeeRule.Fixed(money("2.50"), "fixed");

        assertThrows(IllegalArgumentException.class, () -> rule.calculate(money("0.00")));
        assertThrows(IllegalArgumentException.class, () -> rule.calculate(money("-1.00")));
        assertThrows(IllegalArgumentException.class, () -> rule.calculate(new Money(
                new BigDecimal("1.001"), EGP)));
        assertThrows(IllegalArgumentException.class, () -> rule.calculate(new Money(
                new BigDecimal("1.00"), Currency.getInstance("USD"))));
    }

    @Test
    void rejectsNegativeOrOverPrecisionConfiguredValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new FeeRule.Fixed(money("-0.01"), "fixed"));
        assertThrows(IllegalArgumentException.class,
                () -> new FeeRule.Percentage(new BigDecimal("0.015"), money("1.001"), "mobile"));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }

    private static void assertMoney(String expected, Money actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual.amount()));
        assertEquals(EGP, actual.currency());
    }
}
