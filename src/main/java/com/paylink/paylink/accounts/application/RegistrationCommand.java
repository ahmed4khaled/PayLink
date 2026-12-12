package com.paylink.paylink.accounts.application;

/** Private use-case input for customer self-registration. It intentionally has no role field. */
public record RegistrationCommand(String fullName, String phoneNumber, String password) {
    @Override
    public String toString() {
        return "RegistrationCommand[REDACTED]";
    }
}
