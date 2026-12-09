package com.paylink.paylink.wallet.infrastructure;

import java.util.List;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.application.PersonalWalletProvisioner;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;

/** Creates the immutable wallet identity and its empty available/held ledger buckets. */
@Repository
@Lazy
public class JpaPersonalWalletProvisioner implements PersonalWalletProvisioner {
    private final WalletRepository wallets;
    private final LedgerAccountRepository ledgerAccounts;

    public JpaPersonalWalletProvisioner(WalletRepository wallets, LedgerAccountRepository ledgerAccounts) {
        this.wallets = wallets;
        this.ledgerAccounts = ledgerAccounts;
    }

    @Override
    public WalletId provisionPersonalWallet(AccountId accountId) {
        var walletId = UUID.randomUUID();
        wallets.saveAndFlush(new WalletEntity(walletId, accountId.value()));
        ledgerAccounts.saveAllAndFlush(List.of(
                new LedgerAccountEntity(UUID.randomUUID(), walletId, LedgerAccountEntity.Kind.AVAILABLE),
                new LedgerAccountEntity(UUID.randomUUID(), walletId, LedgerAccountEntity.Kind.HELD)));
        return new WalletId(walletId);
    }
}
