package com.paylink.paylink.accounts.infrastructure;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.application.PhoneNumberNormalizer;
import com.paylink.paylink.accounts.application.AccountRegistrationException;
import com.paylink.paylink.shared.AccountCredentialVerifier;
import com.paylink.paylink.shared.AccountCredentialVerifier.VerifiedAccount;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountCredentialVerifier.CredentialCheck;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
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
    public CredentialCheck check(String phoneNumber, CharSequence password) {
        String normalized;
        try {
            normalized = phoneNumbers.normalize(phoneNumber);
        } catch (AccountRegistrationException invalidPhone) {
            credentialService.matches(password, dummyPasswordHash);
            return new CredentialCheck(Optional.empty(), false);
        }
        var account = accounts.findByNormalizedPhone(normalized);
        if (account.isEmpty()) {
            credentialService.matches(password, dummyPasswordHash);
            return new CredentialCheck(Optional.empty(), false);
        }
        var credential = credentials.findById(account.orElseThrow().accountId().value());
        if (credential.isEmpty()) {
            credentialService.matches(password, dummyPasswordHash);
            return new CredentialCheck(Optional.of(account.orElseThrow().accountId()), false);
        }
        boolean matched = credentialService.matches(password, credential.orElseThrow().passwordHash());
        return new CredentialCheck(Optional.of(account.orElseThrow().accountId()), matched);
    }

    @Override
    public Optional<VerifiedAccount> find(AccountId accountId) {
        return accounts.findById(accountId.value())
                .map(account -> new VerifiedAccount(account.accountId(), account.role()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = false)
    public Optional<VerifiedAccount> lockForAuthentication(AccountId accountId) {
        return accounts.lockById(accountId.value())
                .map(account -> new VerifiedAccount(account.accountId(), account.role()));
    }
}
