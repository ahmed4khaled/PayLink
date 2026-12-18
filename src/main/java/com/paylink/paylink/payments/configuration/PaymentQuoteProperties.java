package com.paylink.paylink.payments.configuration;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration properties for Payment quote creation and lifetime. */
@ConfigurationProperties("paylink.payments")
public record PaymentQuoteProperties(@DefaultValue("PT5M") Duration quoteLifetime) {
    public static final Duration DEFAULT_QUOTE_LIFETIME = Duration.ofMinutes(5);

    public PaymentQuoteProperties {
        if (quoteLifetime == null) {
            quoteLifetime = DEFAULT_QUOTE_LIFETIME;
        }
        if (!quoteLifetime.isPositive() || !quoteLifetime.truncatedTo(ChronoUnit.MICROS).isPositive()) {
            throw new IllegalArgumentException("paylink.payments.quote-lifetime must be at least 1 microsecond");
        }
    }
}
