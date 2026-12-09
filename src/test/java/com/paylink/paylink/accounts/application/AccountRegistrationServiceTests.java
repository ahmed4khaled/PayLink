package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.shared.ContractIds.WalletId;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class AccountRegistrationServiceTests {
    private static final AccountId ACCOUNT_ID = new AccountId(UUID.randomUUID());
    private static final WalletId WALLET_ID = new WalletId(UUID.randomUUID());

    private final AccountRepository accounts = org.mockito.Mockito.mock(AccountRepository.class);
    private final CredentialService credentials = org.mockito.Mockito.mock(CredentialService.class);
    private final AccountRegistrationTransaction registrationTransaction =
            org.mockito.Mockito.mock(AccountRegistrationTransaction.class);
    private final AccountRegistrationService service = new AccountRegistrationService(accounts, credentials,
            new PhoneNumberNormalizer(), registrationTransaction);

    @Test
    void normalizesNationalAndInternationalPhonesAndUsesOnlyCustomerBasicDefaults() {
        when(accounts.existsByNormalizedPhone("+201001234567")).thenReturn(false);
        when(credentials.hash("password" )).thenReturn("encoded");
        when(registrationTransaction.register(any(), any(), any())).thenReturn(new AccountView(ACCOUNT_ID,
                AccountRole.CUSTOMER, VerificationLevel.BASIC, Optional.of(WALLET_ID)));

        var result = service.register(new RegistrationCommand("Sama Sayed", "01001234567", "password"));

        assertEquals(AccountRole.CUSTOMER, result.role());
        assertEquals(VerificationLevel.BASIC, result.verificationLevel());
        assertEquals(Optional.of(WALLET_ID), result.personalWalletId());
        verify(registrationTransaction).register(any(), org.mockito.ArgumentMatchers.eq("+201001234567"),
                org.mockito.ArgumentMatchers.eq("encoded"));

        when(accounts.existsByNormalizedPhone("+442079460123")).thenReturn(false);
        service.register(new RegistrationCommand("Sama Sayed", "+44 20 7946 0123", "password"));
        verify(registrationTransaction).register(any(), org.mockito.ArgumentMatchers.eq("+442079460123"),
                org.mockito.ArgumentMatchers.eq("encoded"));
    }

    @Test
    void rejectsInvalidOrAmbiguousPhoneAndMissingMandatoryValues() {
        assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "not a phone", "password")));
        assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567 ext 55", "password")));
        assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand(" ", "01001234567", "password")));
        assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567", "")));
        verify(registrationTransaction, never()).register(any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "   ", "\t", "\n"})
    void rejectsNullEmptyAndWhitespaceOnlyPasswords(String password) {
        var failure = assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567", password)));
        assertEquals(AccountRegistrationException.Reason.INVALID_INPUT, failure.reason());
        verify(accounts, never()).existsByNormalizedPhone(any());
        verify(credentials, never()).hash(any());
        verify(registrationTransaction, never()).register(any(), any(), any());
    }

    @Test
    void translatesInitialLookupFailureWithoutExposingDatabaseDetails() {
        when(accounts.existsByNormalizedPhone("+201001234567"))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("secret database detail"));
        var failure = assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567", "password")));
        assertEquals(AccountRegistrationException.Reason.PERSISTENCE_FAILURE, failure.reason());
        assertNull(failure.getCause());
        verify(credentials, never()).hash(any());
    }

    @Test
    void rejectsDuplicateCanonicalPhoneWithoutHashingPassword() {
        when(accounts.existsByNormalizedPhone("+201001234567")).thenReturn(true);

        var failure = assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "+20 100 123 4567", "password")));

        assertEquals(AccountRegistrationException.Reason.DUPLICATE_PHONE, failure.reason());
        verify(credentials, never()).hash(any());
        verify(registrationTransaction, never()).register(any(), any(), any());
    }

    @Test
    void translatesConcurrentUniquePhoneRaceAfterTheTransactionRollsBack() {
        when(accounts.existsByNormalizedPhone("+201001234567")).thenReturn(false, true);
        when(credentials.hash("password")).thenReturn("encoded");
        when(registrationTransaction.register(any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        var failure = assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567", "password")));

        assertEquals(AccountRegistrationException.Reason.DUPLICATE_PHONE, failure.reason());
    }

    @Test
    void persistenceFailuresDoNotExposeCredentialOrDatabaseDetails() {
        when(accounts.existsByNormalizedPhone("+201001234567")).thenReturn(false);
        when(credentials.hash("password")).thenReturn("encoded");
        when(registrationTransaction.register(any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("password_hash=encoded-secret"));

        var failure = assertThrows(AccountRegistrationException.class,
                () -> service.register(new RegistrationCommand("Sama", "01001234567", "password")));

        assertEquals(AccountRegistrationException.Reason.PERSISTENCE_FAILURE, failure.reason());
        assertNull(failure.getCause());
        org.junit.jupiter.api.Assertions.assertFalse(failure.getMessage().contains("encoded-secret"));
    }
}
