package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;

import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;

class ElectroCoV2MoneyTests {
    @Test
    void convertsEgpToIntegerPiastersAndBackExactly() {
        var egp = Currency.getInstance("EGP");
        assertEquals(100L, ElectroCoV2Money.toPiasters(new Money(new BigDecimal("1"), egp)));
        assertEquals(1234L, ElectroCoV2Money.toPiasters(new Money(new BigDecimal("12.34"), egp)));
        assertEquals(1L, ElectroCoV2Money.toPiasters(new Money(new BigDecimal("0.01"), egp)));
        assertEquals(new Money(new BigDecimal("12.34"), egp), ElectroCoV2Money.fromPiasters(1234));
    }

    @Test
    void rejectsFractionalPiastersOverflowUnsupportedCurrencyAndNegativeWireAmount() {
        assertThrows(IllegalArgumentException.class, () -> ElectroCoV2Money.toPiasters(
                new Money(new BigDecimal("0.001"), Currency.getInstance("EGP"))));
        assertThrows(IllegalArgumentException.class, () -> ElectroCoV2Money.toPiasters(
                new Money(new BigDecimal("99999999999999999"), Currency.getInstance("EGP"))));
        assertThrows(IllegalArgumentException.class, () -> ElectroCoV2Money.toPiasters(
                new Money(BigDecimal.ONE, Currency.getInstance("USD"))));
        assertThrows(IllegalArgumentException.class, () -> ElectroCoV2Money.fromPiasters(-1));
    }
}
