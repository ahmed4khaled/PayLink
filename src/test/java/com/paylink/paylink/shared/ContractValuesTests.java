package com.paylink.paylink.shared;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.HashMap;
import java.util.Map;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContractValuesTests {

    @Test
    void acceptsTokenBoundsAndPreservesCase() {
        assertDoesNotThrow(() -> new PaymentReference("A"));
        assertDoesNotThrow(() -> new PaymentReference("A".repeat(60) + ".:_-"));
        assertThrows(IllegalArgumentException.class, () -> new PaymentReference("A".repeat(65)));
        assertNotEquals(new PaymentReference("Pay-1"), new PaymentReference("pay-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " Pay", "Pay ", "-Pay", "p,ay", "p/ay", "p\tay", "é"})
    void rejectsInvalidTokens(String value) {
        assertThrows(IllegalArgumentException.class, () -> new PaymentReference(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "1.005", "1.000", "10000000000000000.00"})
    void rejectsNegativeOverscaleAndOutOfRangeMoney(String value) {
        assertThrows(IllegalArgumentException.class, () -> ContractValues.egp(egp(value)));
    }

    @Test
    void validatesCurrencyPrincipalAndMaximumSum() {
        assertThrows(IllegalArgumentException.class,
                () -> ContractValues.egp(new Money(BigDecimal.ONE, Currency.getInstance("USD"))));
        assertDoesNotThrow(() -> ContractValues.egp(egp("9999999999999999.99")));
        assertDoesNotThrow(() -> ContractValues.split(egp("9999999999999999.99"), egp("0")));
        assertThrows(IllegalArgumentException.class, () -> ContractValues.positiveEgp(egp("0.00")));
        assertThrows(IllegalArgumentException.class,
                () -> ContractValues.split(egp("9999999999999999.99"), egp("0.01")));
    }

    @Test
    void comparesTotalsNumericallyWithoutChangingMoneyEquality() {
        assertDoesNotThrow(() -> ContractValues.total(egp("1.0"), egp("0"), egp("1.00")));
        assertThrows(IllegalArgumentException.class, () -> ContractValues.total(egp("1.00"), egp("0"), egp("1.01")));
        assertNotEquals(egp("1.0"), egp("1.00"));
    }

    @Test
    void copiesSubscriberFieldsAndPreservesLeadingZeros() {
        var values = new HashMap<>(Map.of("meterNumber", "00123"));
        var snapshot = ContractValues.subscriberFields(values);
        values.put("meterNumber", "999");
        assertEquals(Map.of("meterNumber", "00123"), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.put("meterNumber", "777"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " 123", "123 ", "1\n23"})
    void rejectsInvalidSubscriberValues(String value) {
        assertThrows(IllegalArgumentException.class,
                () -> ContractValues.subscriberFields(Map.of("meterNumber", value)));
    }

    @Test
    void rejectsInvalidFieldNamesCountsAndUnencodableUtf8() {
        assertThrows(IllegalArgumentException.class, () -> ContractValues.subscriberFields(Map.of()));
        var fields = new HashMap<String, String>();
        for (int i = 0; i < 17; i++) {
            fields.put("field" + i, "1");
        }
        assertThrows(IllegalArgumentException.class, () -> ContractValues.subscriberFields(fields));
        assertThrows(IllegalArgumentException.class, () -> ContractValues.subscriberFields(Map.of("meter number", "1")));
        assertThrows(IllegalArgumentException.class,
                () -> ContractValues.subscriberFields(Map.of("meterNumber", String.valueOf((char) 0xD800))));
        assertThrows(IllegalArgumentException.class,
                () -> ContractValues.subscriberFields(Map.of("meterNumber", "1".repeat(129))));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }
}
