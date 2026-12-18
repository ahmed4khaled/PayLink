package com.paylink.paylink.wallet.api;

import java.util.Optional;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;

/** Wallet-owned read capability for resolving an account's personal wallet identity. */
public interface PersonalWalletLookup {
    Optional<WalletId> findPersonalWalletId(AccountId accountId);
}
