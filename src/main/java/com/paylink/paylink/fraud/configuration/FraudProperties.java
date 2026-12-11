package com.paylink.paylink.fraud.configuration;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Currency;
import java.util.Objects;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("paylink.fraud")
public record FraudProperties(BigDecimal basicDailyLimit, BigDecimal verifiedDailyLimit,
        BigDecimal singleMinimum, BigDecimal singleMaximum, Integer maximumQualifyingAttempts,
        Duration rollingWindow, Duration velocityBlockDuration) {
    private static final Currency EGP = Currency.getInstance("EGP");

    public FraudProperties {
        validateAmount(basicDailyLimit, "basic-daily-limit");
        validateAmount(verifiedDailyLimit, "verified-daily-limit");
        validateAmount(singleMinimum, "single-minimum");
        validateAmount(singleMaximum, "single-maximum");
        if (singleMinimum.compareTo(singleMaximum) > 0) {
            throw new IllegalArgumentException("paylink.fraud.single-minimum must not exceed single-maximum");
        }
        Objects.requireNonNull(maximumQualifyingAttempts, "paylink.fraud.maximum-qualifying-attempts is required");
        if (maximumQualifyingAttempts <= 0) {
            throw new IllegalArgumentException("paylink.fraud.maximum-qualifying-attempts must be positive");
        }
        validateDuration(rollingWindow, "rolling-window");
        validateDuration(velocityBlockDuration, "velocity-block-duration");
    }

    public LimitSnapshot limitsFor(VerificationLevel level) {
        var dailyLimit = switch (level) {
            case BASIC -> basicDailyLimit;
            case VERIFIED -> verifiedDailyLimit;
        };
        return new LimitSnapshot(egp(singleMinimum), egp(singleMaximum), egp(dailyLimit));
    }

    private static void validateAmount(BigDecimal amount, String property) {
        var key = "paylink.fraud." + property;
        Objects.requireNonNull(amount, key + " is required");
        try {
            ContractValues.positiveEgp(egp(amount));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(key + " must be positive EGP within NUMERIC(18,2)", invalid);
        }
    }

    private static void validateDuration(Duration duration, String property) {
        var key = "paylink.fraud." + property;
        Objects.requireNonNull(duration, key + " is required");
        if (!duration.isPositive()) {
            throw new IllegalArgumentException(key + " must be positive");
        }
    }

    private static Money egp(BigDecimal amount) {
        return new Money(amount, EGP);
    }
}
