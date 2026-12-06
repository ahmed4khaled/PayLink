package com.paylink.paylink.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import org.junit.jupiter.api.Test;

class AccountAndActorContractTests {
    private static final AccountId PAYER = new AccountId(new UUID(0, 1));
    private static final CorrelationId TRACE = new CorrelationId(new UUID(0, 2));

    @Test
    void holdsServerAccountFactsAndDistinguishesActorTypes() {
        var wallet = new WalletId(new UUID(0, 3));
        var view = new AccountView(PAYER, AccountRole.CUSTOMER, VerificationLevel.BASIC, Optional.of(wallet));
        var snapshot = new AccountSnapshot(view, AdmissionBlockStatus.BLOCKED);
        var payer = new Authenticated(PAYER, AccountRole.CUSTOMER, TRACE);
        var system = new SystemActor("payment-outcomes", TRACE);

        assertEquals(payer.accountId(), snapshot.account().accountId());
        assertEquals(Optional.of(wallet), snapshot.account().personalWalletId());
        assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
        assertEquals(payer.correlationId(), system.correlationId());
        assertNotEquals(payer, system);
    }

    @Test
    void requiresActorAndAccountFacts() {
        assertThrows(NullPointerException.class, () -> new Authenticated(null, AccountRole.CUSTOMER, TRACE));
        assertThrows(NullPointerException.class, () -> new Authenticated(PAYER, null, TRACE));
        assertThrows(NullPointerException.class, () -> new Authenticated(PAYER, AccountRole.CUSTOMER, null));
        assertThrows(IllegalArgumentException.class, () -> new SystemActor("invalid actor", TRACE));
        assertThrows(NullPointerException.class, () -> new SystemActor("payment-outcomes", null));
        assertThrows(NullPointerException.class,
                () -> new AccountView(PAYER, AccountRole.CUSTOMER, VerificationLevel.BASIC, null));
        var view = new AccountView(PAYER, AccountRole.CUSTOMER, VerificationLevel.BASIC, Optional.empty());
        assertThrows(NullPointerException.class, () -> new AccountSnapshot(view, null));
    }
}
