package com.paylink.paylink.accounts.application;

/** Safe registration failure without echoing phone numbers, passwords, or encoded credentials. */
public final class AccountRegistrationException extends RuntimeException {
    private final Reason reason;

    public AccountRegistrationException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public enum Reason { INVALID_INPUT, DUPLICATE_PHONE, PERSISTENCE_FAILURE }
}
