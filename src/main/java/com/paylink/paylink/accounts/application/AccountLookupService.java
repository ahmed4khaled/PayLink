package com.paylink.paylink.accounts.application;

import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accounts application boundary for self-profile and privileged account lookup. */
@Service
@Lazy
public class AccountLookupService {
    private final AccountRepository accounts;

    public AccountLookupService(AccountRepository accounts) {
        this.accounts = Objects.requireNonNull(accounts);
    }

    @Transactional(readOnly = true)
    public AccountProfile current(Authenticated actor) {
        return profile(requirePersistedActor(actor));
    }

    @Transactional(readOnly = true)
    public AccountProfile lookup(UUID targetAccountId, Authenticated actor) {
        Objects.requireNonNull(targetAccountId);
        var persisted = requirePersistedActor(actor);
        if (persisted.role() != AccountRole.ADMIN && persisted.role() != AccountRole.SUPPORT) {
            throw new SecurityException("Admin or Support account lookup is required");
        }
        var target = accounts.findById(targetAccountId)
                .orElseThrow(() -> new java.util.NoSuchElementException("Account not found"));
        return profile(target);
    }

    private AccountEntity requirePersistedActor(Authenticated actor) {
        Objects.requireNonNull(actor);
        var persisted = accounts.findById(actor.accountId().value())
                .orElseThrow(() -> new SecurityException("Authenticated account is unavailable"));
        if (persisted.role() != actor.role()) {
            throw new SecurityException("Authenticated role no longer matches the persisted account");
        }
        return persisted;
    }

    private static AccountProfile profile(AccountEntity account) {
        return new AccountProfile(account.accountId(), account.fullName(), account.normalizedPhone(),
                account.role(), account.verificationLevel());
    }

    public record AccountProfile(AccountId accountId, String fullName, String phoneNumber, AccountRole role,
            VerificationLevel verificationLevel) { }
}
