package com.paylink.paylink.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;

import org.junit.jupiter.api.Test;

class MoneyTests {

    private static final Currency EGP = Currency.getInstance("EGP");

    @Test
    void addsAndSubtractsExactly() {
        Money principal = new Money(new BigDecimal("350.00"), EGP);
        Money fee = new Money(new BigDecimal("2.50"), EGP);

        Money total = principal.add(fee);

        assertEquals(new Money(new BigDecimal("352.50"), EGP), total);
        assertEquals(principal, total.subtract(fee));
    }

    @Test
    void preservesPrecisionWithoutChoosingARoundingPolicy() {
        Money amount = new Money(new BigDecimal("1.005"), EGP);
        Money adjustment = new Money(new BigDecimal("0.001"), EGP);

        assertEquals(new BigDecimal("1.006"), amount.add(adjustment).amount());
    }

    @Test
    void rejectsArithmeticAcrossCurrencies() {
        Money amount = new Money(BigDecimal.ONE, EGP);
        Money other = new Money(BigDecimal.ONE, Currency.getInstance("USD"));

        assertThrows(IllegalArgumentException.class, () -> amount.add(other));
        assertThrows(IllegalArgumentException.class, () -> amount.subtract(other));
    }
}
