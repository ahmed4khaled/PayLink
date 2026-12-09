package com.paylink.paylink.wallet.api;

import java.util.UUID;

import com.paylink.paylink.shared.ContractIds.WalletId;

/** Wallet-owned provisioning capability used by account registration. */
public interface PersonalWalletProvisioner {
    WalletId provisionPersonalWallet(UUID accountId);
}
