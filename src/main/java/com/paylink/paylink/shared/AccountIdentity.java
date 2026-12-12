package com.paylink.paylink.shared;

import java.util.UUID;

/** Strong account identity facts shared by modules that need to name or classify an account. */
public final class AccountIdentity {
    private AccountIdentity() {
    }

    public record AccountId(UUID value) {
        public AccountId {
            ContractValues.id(value);
        }
    }

    public enum AccountRole { CUSTOMER, AGENT, ADMIN, SUPPORT }
}
