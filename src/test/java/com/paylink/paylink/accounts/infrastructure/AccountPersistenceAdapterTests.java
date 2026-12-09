package com.paylink.paylink.accounts.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.api.PersonalWalletLookup;
import org.junit.jupiter.api.Test;

class AccountPersistenceAdapterTests {
    private static final AccountId ACCOUNT_ID = new AccountId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
    private static final UUID WALLET_UUID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final AccountRepository repository = mock(AccountRepository.class);
    private final PersonalWalletLookup personalWallets = mock(PersonalWalletLookup.class);
    private final AccountPersistenceAdapter adapter = new AccountPersistenceAdapter(repository, personalWallets);

    @Test
    void getMapsAccountFactsAndOptionalPersonalWallet() {
        var entity = account();
        when(repository.findById(ACCOUNT_ID.value())).thenReturn(Optional.of(entity));
        when(personalWallets.findPersonalWalletId(ACCOUNT_ID.value())).thenReturn(Optional.of(new WalletId(WALLET_UUID)));

        var view = adapter.get(ACCOUNT_ID);

        assertEquals(ACCOUNT_ID, view.accountId());
        assertEquals(AccountRole.AGENT, view.role());
        assertEquals(VerificationLevel.VERIFIED, view.verificationLevel());
        assertEquals(Optional.of(new WalletId(WALLET_UUID)), view.personalWalletId());
    }

    @Test
    void getThrowsTheContractExceptionForAMissingAccount() {
        when(repository.findById(ACCOUNT_ID.value())).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () -> adapter.get(ACCOUNT_ID));
    }

    @Test
    void getPreservesAnAbsentPersonalWallet() {
        when(repository.findById(ACCOUNT_ID.value())).thenReturn(Optional.of(account()));
        when(personalWallets.findPersonalWalletId(ACCOUNT_ID.value())).thenReturn(Optional.empty());

        var view = adapter.get(ACCOUNT_ID);

        assertEquals(Optional.empty(), view.personalWalletId());
    }

    @Test
    void lockForAdmissionMapsTheAccountAndBlockedStatus() {
        var entity = account();
        when(repository.lockById(ACCOUNT_ID.value())).thenReturn(Optional.of(entity));
        when(personalWallets.findPersonalWalletId(ACCOUNT_ID.value())).thenReturn(Optional.of(new WalletId(WALLET_UUID)));
        when(repository.hasActiveBlock(ACCOUNT_ID.value())).thenReturn(true);

        var snapshot = adapter.lockForAdmission(ACCOUNT_ID);

        assertEquals(ACCOUNT_ID, snapshot.account().accountId());
        assertEquals(AccountRole.AGENT, snapshot.account().role());
        assertEquals(VerificationLevel.VERIFIED, snapshot.account().verificationLevel());
        assertEquals(Optional.of(new WalletId(WALLET_UUID)), snapshot.account().personalWalletId());
        assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
    }

    @Test
    void lockForAdmissionThrowsTheContractExceptionForAMissingAccount() {
        when(repository.lockById(ACCOUNT_ID.value())).thenReturn(Optional.empty());

        assertThrows(NoSuchElementException.class, () -> adapter.lockForAdmission(ACCOUNT_ID));
    }

    private AccountEntity account() {
        return new AccountEntity(ACCOUNT_ID, "+201000000000", "Sama Sayed", AccountRole.AGENT,
                VerificationLevel.VERIFIED);
    }
}
