package com.paylink.paylink.wallet.infrastructure;

import java.util.Optional;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.application.PersonalWalletLookup;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Resolves personal wallet identity without exposing Wallet persistence to other modules. */
@Repository
@Lazy
@Transactional(readOnly = true)
public class JpaPersonalWalletLookup implements PersonalWalletLookup {
    private final WalletRepository wallets;

    public JpaPersonalWalletLookup(WalletRepository wallets) {
        this.wallets = wallets;
    }

    @Override
    public Optional<WalletId> findPersonalWalletId(AccountId accountId) {
        return wallets.findByAccountId(accountId.value()).map(wallet -> new WalletId(wallet.id()));
    }
}
