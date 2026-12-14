package com.paylink.paylink.payments.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class PaymentQuotePropertiesTests {

    @Test
    void defaultsQuoteLifetimeToFiveMinutes() {
        var properties = new PaymentQuoteProperties(null);

        assertEquals(Duration.ofMinutes(5), properties.quoteLifetime());
    }

    @Test
    void acceptsConfiguredPositiveLifetime() {
        var properties = new PaymentQuoteProperties(Duration.ofSeconds(90));

        assertEquals(Duration.ofSeconds(90), properties.quoteLifetime());
    }

    @Test
    void rejectsZeroNegativeOrSubMicrosecondLifetime() {
        assertThrows(IllegalArgumentException.class, () -> new PaymentQuoteProperties(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new PaymentQuoteProperties(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> new PaymentQuoteProperties(Duration.ofNanos(500)));
    }
}
