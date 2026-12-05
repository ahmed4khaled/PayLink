package com.paylink.paylink.accounts.api;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.ContractValues;

/** Accounts-owned identity and admission facts for trusted callers. */
public interface AccountPort {
    /**
     * Returns account facts, including the Accounts-owned personal wallet association when present.
     * A read view does not acquire an admission lock or authorize wallet access.
     *
     * @throws NoSuchElementException if the account is unknown
     */
    AccountView get(AccountId accountId);

    /**
     * Locks the payer account in the caller's transaction. Payment must use the trusted payer ID,
     * resolve replay before new admission effects, and resolve the personal wallet from this snapshot.
     *
     * @throws NoSuchElementException if the account is unknown
     */
    AccountSnapshot lockForAdmission(AccountId accountId);

    record AccountId(UUID value) {
        public AccountId {
            ContractValues.id(value);
        }
    }

    enum AccountRole { CUSTOMER, AGENT, ADMIN, SUPPORT }

    enum VerificationLevel { BASIC, VERIFIED }

    enum AdmissionBlockStatus { CLEAR, BLOCKED }

    record AccountView(AccountId accountId, AccountRole role,
            VerificationLevel verificationLevel, Optional<WalletId> personalWalletId) {
        public AccountView {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(role);
            Objects.requireNonNull(verificationLevel);
            Objects.requireNonNull(personalWalletId);
        }
    }

    record AccountSnapshot(AccountView account, AdmissionBlockStatus blockStatus) {
        public AccountSnapshot {
            Objects.requireNonNull(account);
            Objects.requireNonNull(blockStatus);
        }
    }
}
