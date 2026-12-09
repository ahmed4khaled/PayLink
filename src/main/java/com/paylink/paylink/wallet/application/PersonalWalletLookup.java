package com.paylink.paylink.wallet.application;

import java.util.Optional;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;

/** Wallet-owned read capability for resolving an account's personal wallet identity. */
public interface PersonalWalletLookup {
    Optional<WalletId> findPersonalWalletId(AccountId accountId);
}
