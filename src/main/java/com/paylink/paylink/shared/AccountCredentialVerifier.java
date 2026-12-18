package com.paylink.paylink.shared;

import java.util.Optional;
import java.util.Objects;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;

/** Public verification boundary implemented by Accounts and consumed by Authentication. */
public interface AccountCredentialVerifier {
    CredentialCheck check(String phoneNumber, CharSequence password);

    Optional<VerifiedAccount> find(AccountId accountId);

    Optional<VerifiedAccount> lockForAuthentication(AccountId accountId);

    record CredentialCheck(Optional<AccountId> accountId, boolean passwordMatches) {
        public CredentialCheck {
            Objects.requireNonNull(accountId);
            if (accountId.isEmpty() && passwordMatches) {
                throw new IllegalArgumentException("Unknown accounts cannot have matching credentials");
            }
        }
    }

    record VerifiedAccount(AccountId accountId, AccountRole role) { }
}
