package com.paylink.paylink.shared;

import java.util.Optional;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;

/** Public verification boundary implemented by Accounts and consumed by Authentication. */
public interface AccountCredentialVerifier {
    Optional<VerifiedAccount> verify(String phoneNumber, CharSequence password);

    Optional<VerifiedAccount> find(AccountId accountId);

    record VerifiedAccount(AccountId accountId, AccountRole role) { }
}
