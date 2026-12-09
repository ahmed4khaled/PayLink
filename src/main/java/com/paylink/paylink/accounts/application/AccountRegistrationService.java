package com.paylink.paylink.accounts.application;

import java.util.Objects;

import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/** Coordinates safe customer registration; database writes are delegated to one transaction bean. */
@Service
@Lazy
public class AccountRegistrationService {
    private final AccountRepository accounts;
    private final CredentialService credentials;
    private final PhoneNumberNormalizer phoneNumbers;
    private final AccountRegistrationTransaction registrationTransaction;

    public AccountRegistrationService(AccountRepository accounts, CredentialService credentials,
            PhoneNumberNormalizer phoneNumbers, AccountRegistrationTransaction registrationTransaction) {
        this.accounts = Objects.requireNonNull(accounts);
        this.credentials = Objects.requireNonNull(credentials);
        this.phoneNumbers = Objects.requireNonNull(phoneNumbers);
        this.registrationTransaction = Objects.requireNonNull(registrationTransaction);
    }

    public AccountView register(RegistrationCommand command) {
        Objects.requireNonNull(command);
        if (command.fullName() == null || command.fullName().isBlank()
                || command.password() == null || command.password().isBlank()) {
            throw invalidInput();
        }

        var normalizedPhone = phoneNumbers.normalize(command.phoneNumber());
        try {
            if (accounts.existsByNormalizedPhone(normalizedPhone)) {
                throw duplicatePhone();
            }
        } catch (AccountRegistrationException duplicate) {
            throw duplicate;
        } catch (RuntimeException lookupFailure) {
            throw persistenceFailure();
        }

        var passwordHash = credentials.hash(command.password());
        try {
            return registrationTransaction.register(command.fullName(), normalizedPhone, passwordHash);
        } catch (RuntimeException failure) {
            try {
                if (accounts.existsByNormalizedPhone(normalizedPhone)) {
                    throw duplicatePhone();
                }
            } catch (AccountRegistrationException duplicate) {
                throw duplicate;
            } catch (RuntimeException lookupFailure) {
                throw persistenceFailure();
            }
            throw persistenceFailure();
        }
    }

    private AccountRegistrationException invalidInput() {
        return new AccountRegistrationException(AccountRegistrationException.Reason.INVALID_INPUT);
    }

    private AccountRegistrationException duplicatePhone() {
        return new AccountRegistrationException(AccountRegistrationException.Reason.DUPLICATE_PHONE);
    }

    private AccountRegistrationException persistenceFailure() {
        return new AccountRegistrationException(AccountRegistrationException.Reason.PERSISTENCE_FAILURE);
    }
}
