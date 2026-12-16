package com.paylink.paylink.notifications.configuration;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotEmpty;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.paylink.paylink.notifications.api.NotificationChannel;

@Validated
@ConfigurationProperties(prefix = "paylink.notifications")
public class NotificationsProperties {
    @NotNull
    @NotEmpty
    private Set<NotificationChannel> enabledChannels = EnumSet.of(NotificationChannel.SMS, NotificationChannel.PUSH);
    @Min(0)
    @Max(20)
    private int maxRetries = 3;
    @NotNull
    private Duration retryDelay = Duration.ofMinutes(1);
    @NotNull
    private Duration processingLease = Duration.ofMinutes(2);
    @NotNull
    private Duration pollInterval = Duration.ofSeconds(2);
    @NotNull
    private SimulatedDisposition simulatedDisposition = SimulatedDisposition.DELIVERED;

    public Set<NotificationChannel> getEnabledChannels() {
        return Set.copyOf(enabledChannels);
    }

    public void setEnabledChannels(Set<NotificationChannel> enabledChannels) {
        this.enabledChannels = enabledChannels == null ? null : enabledChannels.isEmpty()
                ? EnumSet.noneOf(NotificationChannel.class) : EnumSet.copyOf(enabledChannels);
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public Duration getProcessingLease() {
        return processingLease;
    }

    public void setProcessingLease(Duration processingLease) {
        this.processingLease = processingLease;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public SimulatedDisposition getSimulatedDisposition() {
        return simulatedDisposition;
    }

    public void setSimulatedDisposition(SimulatedDisposition simulatedDisposition) {
        this.simulatedDisposition = simulatedDisposition;
    }

    @AssertTrue(message = "Notification durations must be non-negative; lease and polling durations must be positive")
    public boolean isTimingConfigurationValid() {
        return retryDelay != null && !retryDelay.isNegative() && processingLease != null
                && !processingLease.isNegative() && !processingLease.isZero() && pollInterval != null
                && !pollInterval.isNegative() && !pollInterval.isZero() && simulatedDisposition != null;
    }

    public enum SimulatedDisposition { DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE, UNCERTAIN }
}
