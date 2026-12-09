package com.paylink.paylink.accounts.application;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.application.PersonalWalletProvisioner;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes the account, credential, personal wallet, and wallet buckets in one local transaction. */
@Service
@Lazy
public class AccountRegistrationTransaction {
    private final AccountRepository accounts;
    private final AccountCredentialRepository credentials;
    private final PersonalWalletProvisioner wallets;

    public AccountRegistrationTransaction(AccountRepository accounts, AccountCredentialRepository credentials,
            PersonalWalletProvisioner wallets) {
        this.accounts = accounts;
        this.credentials = credentials;
        this.wallets = wallets;
    }

    @Transactional
    public AccountView register(String fullName, String normalizedPhone, String passwordHash) {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, normalizedPhone, fullName,
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(accountId, passwordHash));
        WalletId walletId = wallets.provisionPersonalWallet(accountId);
        return new AccountView(accountId, AccountRole.CUSTOMER, VerificationLevel.BASIC,
                Optional.of(walletId));
    }
}
