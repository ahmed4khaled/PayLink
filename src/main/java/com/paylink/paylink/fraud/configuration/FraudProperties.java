package com.paylink.paylink.fraud.configuration;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("paylink.fraud")
public record FraudProperties(Integer maximumQualifyingAttempts, Duration rollingWindow,
        Duration velocityBlockDuration) {
    public FraudProperties {
        Objects.requireNonNull(maximumQualifyingAttempts, "paylink.fraud.maximum-qualifying-attempts is required");
        if (maximumQualifyingAttempts <= 0) {
            throw new IllegalArgumentException("paylink.fraud.maximum-qualifying-attempts must be positive");
        }
        validateDuration(rollingWindow, "rolling-window");
        validateDuration(velocityBlockDuration, "velocity-block-duration");
    }

    private static void validateDuration(Duration duration, String property) {
        var key = "paylink.fraud." + property;
        Objects.requireNonNull(duration, key + " is required");
        if (!duration.isPositive()) {
            throw new IllegalArgumentException(key + " must be positive");
        }
    }
}
