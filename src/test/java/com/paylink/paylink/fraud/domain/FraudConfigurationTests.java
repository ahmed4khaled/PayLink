package com.paylink.paylink.fraud.domain;

import static com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus.CLEAR;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC;
import static com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.VERIFIED;
import static com.paylink.paylink.fraud.domain.FraudPolicy.AmountBasis.PRINCIPAL;
import static com.paylink.paylink.fraud.domain.FraudPolicy.AmountBasis.TOTAL;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.fraud.configuration.FraudProperties;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

class FraudConfigurationTests {
    private static final String PREFIX = "paylink.fraud.";
    private static final Instant ATTEMPT_TIME = Instant.parse("2026-12-09T09:30:00Z");
    private static final Currency EGP = Currency.getInstance("EGP");

    private final ApplicationContextRunner configuration =
            new ApplicationContextRunner().withUserConfiguration(FraudConfiguration.class);
    private final ApplicationContextRunner applicationDefaults =
            configuration.withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void bindsTheExactDefaultsAndSelectsTheLimitsForEachVerificationLevel() {
        applicationDefaults.run(context -> {
            assertThat(context).hasSingleBean(FraudProperties.class).hasSingleBean(FraudPolicy.class);
            var properties = context.getBean(FraudProperties.class);
            assertThat(properties.limitsFor(BASIC)).isEqualTo(limits("5.00", "10000.00", "5000.00"));
            assertThat(properties.limitsFor(VERIFIED)).isEqualTo(limits("5.00", "10000.00", "30000.00"));
            assertThat(properties.maximumQualifyingAttempts()).isEqualTo(5);
            assertThat(properties.rollingWindow()).isEqualTo(Duration.ofSeconds(60));
            assertThat(properties.velocityBlockDuration()).isEqualTo(Duration.ofMinutes(10));

            var policy = context.getBean(FraudPolicy.class);
            var facts = facts(properties.limitsFor(BASIC));
            assertThat(policy.evaluate(facts, PRINCIPAL, TOTAL, 5)).containsExactly(new Approved());
            assertThat(policy.evaluate(facts, PRINCIPAL, TOTAL, 6)).containsExactly(
                    new Rejected("VELOCITY_LIMIT_EXCEEDED", Optional.of(Instant.parse("2026-12-09T09:40:00Z"))));
        });
    }

    @Test
    void bindsOverridesAndUsesTheConfiguredThresholdAndBlockDuration() {
        applicationDefaults.withPropertyValues(
                PREFIX + "basic-daily-limit=4500.23",
                PREFIX + "verified-daily-limit=25000.46",
                PREFIX + "single-minimum=7.01",
                PREFIX + "single-maximum=9999.99",
                PREFIX + "maximum-qualifying-attempts=2",
                PREFIX + "rolling-window=PT37.5S",
                PREFIX + "velocity-block-duration=90s").run(context -> {
                    assertThat(context).hasNotFailed();
                    var properties = context.getBean(FraudProperties.class);
                    assertThat(properties.limitsFor(BASIC)).isEqualTo(limits("7.01", "9999.99", "4500.23"));
                    assertThat(properties.limitsFor(VERIFIED)).isEqualTo(limits("7.01", "9999.99", "25000.46"));
                    assertThat(properties.rollingWindow()).isEqualTo(Duration.ofMillis(37_500));
                    var facts = facts(properties.limitsFor(BASIC));
                    var policy = context.getBean(FraudPolicy.class);
                    assertThat(policy.evaluate(facts, PRINCIPAL, TOTAL, 2)).containsExactly(new Approved());
                    assertThat(policy.evaluate(facts, PRINCIPAL, TOTAL, 3)).containsExactly(new Rejected(
                            "VELOCITY_LIMIT_EXCEEDED", Optional.of(Instant.parse("2026-12-09T09:31:30Z"))));
                });
    }

    @ParameterizedTest
    @CsvSource({
        "basic-daily-limit,0.00", "verified-daily-limit,-0.01", "single-minimum,5.001",
        "single-maximum,10000000000000000.00", "single-minimum,10000.01",
        "maximum-qualifying-attempts,0", "maximum-qualifying-attempts,-1",
        "rolling-window,0s", "rolling-window,-1s", "velocity-block-duration,0s", "velocity-block-duration,-1s"
    })
    void invalidOverridesPreventStartup(String name, String invalid) {
        var key = PREFIX + name;
        applicationDefaults.withPropertyValues(key + "=" + invalid).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(key + " must");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"basic-daily-limit", "verified-daily-limit", "single-minimum", "single-maximum",
        "maximum-qualifying-attempts", "rolling-window", "velocity-block-duration"})
    void eachRequiredValueMustBePresent(String name) throws IOException {
        var key = PREFIX + name;
        var defaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        var otherValues = defaults.stringPropertyNames().stream()
                .filter(property -> property.startsWith(PREFIX) && !property.equals(key))
                .map(property -> property + "=" + defaults.getProperty(property))
                .toArray(String[]::new);
        configuration.withPropertyValues(otherValues).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(key + " is required");
        });
    }

    private static FraudContext facts(LimitSnapshot limits) {
        var payer = new AccountId(new UUID(0, 1));
        var account = new AccountSnapshot(new AccountView(payer, AccountRole.CUSTOMER, BASIC, Optional.empty()), CLEAR);
        var attempt = new AttemptSnapshot(new UUID(0, 2), payer, ATTEMPT_TIME);
        return new FraudContext(account, attempt, egp("350.00"), egp("2.50"), egp("0.00"), limits,
                LocalDate.of(2026, 12, 9));
    }

    private static LimitSnapshot limits(String minimum, String maximum, String daily) {
        return new LimitSnapshot(egp(minimum), egp(maximum), egp(daily));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
