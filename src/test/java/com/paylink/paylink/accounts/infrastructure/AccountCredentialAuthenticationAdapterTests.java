package com.paylink.paylink.accounts.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.application.PhoneNumberNormalizer;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.junit.jupiter.api.Test;

class AccountCredentialAuthenticationAdapterTests {
    private final AccountRepository accounts = org.mockito.Mockito.mock(AccountRepository.class);
    private final AccountCredentialRepository credentials = org.mockito.Mockito.mock(AccountCredentialRepository.class);
    private final CredentialService passwords = org.mockito.Mockito.mock(CredentialService.class);
    private final AccountCredentialAuthenticationAdapter adapter;

    AccountCredentialAuthenticationAdapterTests() {
        when(passwords.hash(org.mockito.ArgumentMatchers.any())).thenReturn("dummy-hash");
        adapter = new AccountCredentialAuthenticationAdapter(accounts, credentials, passwords,
                new PhoneNumberNormalizer());
    }

    @Test
    void normalizesPhoneAndVerifiesThroughAccountsOwnedCredentialService() {
        var id = new AccountId(UUID.randomUUID());
        var account = new AccountEntity(id, "+201001234567", "Test", AccountRole.ADMIN,
                com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC);
        when(accounts.findByNormalizedPhone("+201001234567")).thenReturn(Optional.of(account));
        when(credentials.findById(id.value())).thenReturn(Optional.of(new AccountCredentialEntity(id, "encoded")));
        when(passwords.matches("password", "encoded")).thenReturn(true);

        var result = adapter.verify("01001234567", "password");

        assertTrue(result.isPresent());
        assertEquals(id, result.orElseThrow().accountId());
        assertEquals(AccountRole.ADMIN, result.orElseThrow().role());
        verify(passwords).matches("password", "encoded");
    }

    @Test
    void unknownMalformedAndWrongCredentialsShareEmptyOutcome() {
        when(accounts.findByNormalizedPhone("+201001234567")).thenReturn(Optional.empty());
        when(accounts.findByNormalizedPhone("+201001234568")).thenReturn(Optional.of(new AccountEntity(
                new AccountId(UUID.randomUUID()), "+201001234568", "Test", AccountRole.CUSTOMER,
                com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC)));

        assertTrue(adapter.verify("01001234567", "password").isEmpty());
        assertTrue(adapter.verify("not a phone", "password").isEmpty());
        assertTrue(adapter.verify("01001234568", "wrong").isEmpty());
        verify(passwords).matches("password", "dummy-hash");
        verify(passwords).matches("wrong", "dummy-hash");
        verify(passwords, never()).matches("password", "encoded");
    }
}
