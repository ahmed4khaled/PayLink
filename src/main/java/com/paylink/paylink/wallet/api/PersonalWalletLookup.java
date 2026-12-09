package com.paylink.paylink.wallet.api;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.shared.ContractIds.WalletId;

/** Wallet-owned read capability for resolving an account's personal wallet identity. */
public interface PersonalWalletLookup {
    Optional<WalletId> findPersonalWalletId(UUID accountId);
}
