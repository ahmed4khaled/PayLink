package com.paylink.paylink.wallet.application;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.shared.ContractIds.WalletId;

/** Internal provisioning capability used by customer registration within its database transaction. */
public interface PersonalWalletProvisioner {
    WalletId provisionPersonalWallet(AccountId accountId);
}
