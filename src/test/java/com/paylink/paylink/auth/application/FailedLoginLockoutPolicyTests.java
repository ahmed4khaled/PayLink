package com.paylink.paylink.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class FailedLoginLockoutPolicyTests {
    @Test
    void acceptedDefaultsAreFiveFailuresAndFifteenMinutesButRemainDisabled() {
        var policy = new FailedLoginLockoutPolicy(false, 5, Duration.ofMinutes(15));

        assertFalse(policy.enabled());
        assertEquals(5, policy.maximumFailedAttempts());
        assertEquals(Duration.ofMinutes(15), policy.lockoutDuration());
    }

    @Test
    void rejectsNonPositiveThresholdAndDuration() {
        assertThrows(IllegalArgumentException.class,
                () -> new FailedLoginLockoutPolicy(false, 0, Duration.ofMinutes(15)));
        assertThrows(IllegalArgumentException.class,
                () -> new FailedLoginLockoutPolicy(false, 5, Duration.ZERO));
    }
}
