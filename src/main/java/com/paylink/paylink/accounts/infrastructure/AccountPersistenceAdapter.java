package com.paylink.paylink.accounts.infrastructure;

import java.util.NoSuchElementException;
import java.util.Optional;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.api.PersonalWalletLookup;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists Accounts-owned identity and admission facts behind the public account port. */
@Repository
@Lazy
@Transactional(readOnly = true)
public class AccountPersistenceAdapter implements AccountPort {
    private final AccountRepository accounts;
    private final PersonalWalletLookup personalWallets;

    public AccountPersistenceAdapter(AccountRepository accounts, PersonalWalletLookup personalWallets) {
        this.accounts = accounts;
        this.personalWallets = personalWallets;
    }

    @Override
    public AccountView get(AccountId accountId) {
        var account = accounts.findById(accountId.value())
                .orElseThrow(() -> new NoSuchElementException("Account not found: " + accountId.value()));
        return accountView(account);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountSnapshot lockForAdmission(AccountId accountId) {
        var account = accounts.lockById(accountId.value())
                .orElseThrow(() -> new NoSuchElementException("Account not found: " + accountId.value()));
        var view = accountView(account);
        var blockStatus = accounts.hasActiveBlock(accountId.value())
                ? AdmissionBlockStatus.BLOCKED : AdmissionBlockStatus.CLEAR;
        return new AccountSnapshot(view, blockStatus);
    }

    private AccountView accountView(AccountEntity account) {
        Optional<WalletId> personalWalletId = personalWallets.findPersonalWalletId(account.accountId().value());
        return new AccountView(account.accountId(), account.role(), account.verificationLevel(), personalWalletId);
    }
}
