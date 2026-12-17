package com.paylink.paylink.fees.application;

/** The active rule changed after an administrator read it. */
public class FeeConfigurationConflictException extends RuntimeException {
    public FeeConfigurationConflictException() {
        super("The active fee rule changed; reload the current configuration before retrying");
    }
}
