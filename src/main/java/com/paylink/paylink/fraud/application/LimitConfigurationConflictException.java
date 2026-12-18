package com.paylink.paylink.fraud.application;

/** The configuration changed after the administrator read its current version. */
public class LimitConfigurationConflictException extends IllegalStateException {
    public LimitConfigurationConflictException() {
        super("Payment limits changed; reload the current version before retrying");
    }
}
