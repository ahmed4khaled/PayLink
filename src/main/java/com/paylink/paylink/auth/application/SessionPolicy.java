package com.paylink.paylink.auth.application;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Configurable limits; defaults follow the proposed E03 security baseline. */
@Component
public class SessionPolicy {
    private final Duration absoluteLifetime;
    private final Duration idleTimeout;

    public SessionPolicy(@Value("${paylink.auth.session.absolute-lifetime:PT8H}") Duration absoluteLifetime,
            @Value("${paylink.auth.session.idle-timeout:PT30M}") Duration idleTimeout) {
        if (absoluteLifetime.isZero() || absoluteLifetime.isNegative()
                || idleTimeout.isZero() || idleTimeout.isNegative()
                || idleTimeout.compareTo(absoluteLifetime) > 0) {
            throw new IllegalArgumentException("Session timeouts must be positive and idle <= absolute");
        }
        this.absoluteLifetime = absoluteLifetime;
        this.idleTimeout = idleTimeout;
    }

    public Duration absoluteLifetime() { return absoluteLifetime; }
    public Duration idleTimeout() { return idleTimeout; }
}
