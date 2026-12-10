package com.paylink.paylink.wallet.api;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;

/** Wallet-owned provisioning capability used by account registration. */
public interface PersonalWalletProvisioner {
    WalletId provisionPersonalWallet(AccountId accountId);
}
