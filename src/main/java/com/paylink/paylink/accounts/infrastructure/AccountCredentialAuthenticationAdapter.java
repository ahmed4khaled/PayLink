package com.paylink.paylink.accounts.infrastructure;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.application.PhoneNumberNormalizer;
import com.paylink.paylink.accounts.application.AccountRegistrationException;
import com.paylink.paylink.shared.AccountCredentialVerifier;
import com.paylink.paylink.shared.AccountCredentialVerifier.VerifiedAccount;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Keeps credential lookup, normalization and password verification within Accounts. */
@Repository
@Lazy
@Transactional(readOnly = true)
public class AccountCredentialAuthenticationAdapter implements AccountCredentialVerifier {
    private final AccountRepository accounts;
    private final AccountCredentialRepository credentials;
    private final CredentialService credentialService;
    private final PhoneNumberNormalizer phoneNumbers;
    private final String dummyPasswordHash;

    public AccountCredentialAuthenticationAdapter(AccountRepository accounts,
            AccountCredentialRepository credentials, CredentialService credentialService,
            PhoneNumberNormalizer phoneNumbers) {
        this.accounts = accounts;
        this.credentials = credentials;
        this.credentialService = credentialService;
        this.phoneNumbers = phoneNumbers;
        this.dummyPasswordHash = credentialService.hash(UUID.randomUUID().toString());
    }

    @Override
    public Optional<VerifiedAccount> verify(String phoneNumber, CharSequence password) {
        String normalized;
        try {
            normalized = phoneNumbers.normalize(phoneNumber);
        } catch (AccountRegistrationException invalidPhone) {
            return Optional.empty();
        }
        var account = accounts.findByNormalizedPhone(normalized);
        if (account.isEmpty()) {
            credentialService.matches(password, dummyPasswordHash);
            return Optional.empty();
        }
        var credential = credentials.findById(account.orElseThrow().accountId().value());
        if (credential.isEmpty()) {
            credentialService.matches(password, dummyPasswordHash);
            return Optional.empty();
        }
        if (!credentialService.matches(password, credential.orElseThrow().passwordHash())) {
            return Optional.empty();
        }
        var entity = account.orElseThrow();
        return Optional.of(new VerifiedAccount(entity.accountId(), entity.role()));
    }

    @Override
    public Optional<VerifiedAccount> find(AccountId accountId) {
        return accounts.findById(accountId.value())
                .map(account -> new VerifiedAccount(account.accountId(), account.role()));
    }
}
