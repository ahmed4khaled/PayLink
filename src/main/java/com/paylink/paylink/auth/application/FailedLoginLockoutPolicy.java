package com.paylink.paylink.auth.application;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** E06 defaults remain inert until an operator explicitly enables the pending policy. */
@Component
public class FailedLoginLockoutPolicy {
    private final boolean enabled;
    private final int maximumFailedAttempts;
    private final Duration lockoutDuration;

    public FailedLoginLockoutPolicy(
            @Value("${paylink.auth.lockout.enabled:false}") boolean enabled,
            @Value("${paylink.auth.lockout.maximum-failed-attempts:5}") int maximumFailedAttempts,
            @Value("${paylink.auth.lockout.duration:PT15M}") Duration lockoutDuration) {
        if (maximumFailedAttempts < 1 || lockoutDuration.isZero() || lockoutDuration.isNegative()) {
            throw new IllegalArgumentException("Lockout threshold and duration must be positive");
        }
        this.enabled = enabled;
        this.maximumFailedAttempts = maximumFailedAttempts;
        this.lockoutDuration = lockoutDuration;
    }

    public boolean enabled() { return enabled; }
    public int maximumFailedAttempts() { return maximumFailedAttempts; }
    public Duration lockoutDuration() { return lockoutDuration; }
}
