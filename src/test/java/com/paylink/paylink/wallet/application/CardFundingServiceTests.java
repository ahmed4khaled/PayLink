package com.paylink.paylink.wallet.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.integration.api.CardProviderPort;
import com.paylink.paylink.integration.api.CardProviderPort.CardProviderResult;
import com.paylink.paylink.integration.api.CardProviderPort.Outcome;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingReservation;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingStatus;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CardFundingServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AccountId CUSTOMER = new AccountId(UUID.randomUUID());
    private static final WalletId WALLET = new WalletId(UUID.randomUUID());
    private static final Money AMOUNT = new Money(new BigDecimal("125.00"), EGP);
    private static final Authenticated ACTOR = new Authenticated(CUSTOMER, AccountRole.CUSTOMER,
            new CorrelationId(UUID.randomUUID()));

    @Mock private WalletPort wallet;
    @Mock private CardProviderPort provider;
    private CardFundingService service;
    private String reference;

    @BeforeEach
    void setUp() {
        service = new CardFundingService(wallet, provider);
        reference = "card-" + UUID.randomUUID();
    }

    @Test
    void confirmedChargePostsOnlyTheExistingWalletConfirmedCardCredit() {
        when(wallet.reserveCardTopUp(any())).thenReturn(reservation(true, CardFundingStatus.PENDING));
        when(provider.charge(any())).thenReturn(new CardProviderResult(Outcome.CONFIRMED, "card-txn-1", "approved"));
        when(wallet.creditConfirmedCardTopUp(any())).thenReturn(new WalletPort.TopUpResult(UUID.randomUUID(), WALLET,
                new WalletPort.MovementRef(UUID.randomUUID()), false));

        var result = service.topUp(CUSTOMER, AMOUNT, "key-1", "test_card_1", ACTOR);

        assertEquals(CardFundingStatus.CONFIRMED, result.status());
        verify(wallet).creditConfirmedCardTopUp(any(ConfirmedCardTopUpCommand.class));
    }

    @Test
    void declineNeverCreditsAndIsPersisted() {
        when(wallet.reserveCardTopUp(any())).thenReturn(reservation(true, CardFundingStatus.PENDING));
        when(provider.charge(any())).thenReturn(new CardProviderResult(Outcome.DECLINED, null, "card-declined"));

        assertEquals(CardFundingStatus.DECLINED,
                service.topUp(CUSTOMER, AMOUNT, "key-2", "test_card_1", ACTOR).status());

        verify(wallet).recordCardTopUpOutcome(reference, CardFundingStatus.DECLINED, ACTOR);
        verify(wallet, never()).creditConfirmedCardTopUp(any());
    }

    @Test
    void timeoutOrUnknownOutcomeNeverCreditsAndReplayOnlyLooksUpStatus() {
        when(wallet.reserveCardTopUp(any())).thenReturn(reservation(true, CardFundingStatus.PENDING),
                reservation(false, CardFundingStatus.UNKNOWN));
        when(provider.charge(any())).thenReturn(new CardProviderResult(Outcome.UNKNOWN, null, "timeout"));
        when(provider.lookup(reference)).thenReturn(new CardProviderResult(Outcome.UNKNOWN, null, "unknown"));

        assertEquals(CardFundingStatus.UNKNOWN,
                service.topUp(CUSTOMER, AMOUNT, "key-3", "test_card_1", ACTOR).status());
        assertEquals(CardFundingStatus.UNKNOWN,
                service.topUp(CUSTOMER, AMOUNT, "key-3", "test_card_1", ACTOR).status());

        verify(provider).charge(any());
        verify(provider).lookup(reference);
        verify(wallet, never()).creditConfirmedCardTopUp(any());
    }

    @Test
    void recoveryAfterLocalCreditFailureQueriesAndDoesNotChargeAgain() {
        when(wallet.reserveCardTopUp(any())).thenReturn(reservation(true, CardFundingStatus.PENDING),
                reservation(false, CardFundingStatus.UNKNOWN));
        when(provider.charge(any())).thenReturn(new CardProviderResult(Outcome.CONFIRMED, "card-txn-2", "approved"));
        when(provider.lookup(reference)).thenReturn(new CardProviderResult(Outcome.CONFIRMED,
                "card-txn-2", "approved"));
        when(wallet.creditConfirmedCardTopUp(any())).thenThrow(new IllegalStateException("local database failure"))
                .thenReturn(new WalletPort.TopUpResult(UUID.randomUUID(), WALLET,
                        new WalletPort.MovementRef(UUID.randomUUID()), false));

        assertThrows(IllegalStateException.class,
                () -> service.topUp(CUSTOMER, AMOUNT, "key-4", "test_card_1", ACTOR));
        assertEquals(CardFundingStatus.CONFIRMED,
                service.topUp(CUSTOMER, AMOUNT, "key-4", "test_card_1", ACTOR).status());

        verify(provider).charge(any());
        verify(provider).lookup(reference);
    }

    @Test
    void rejectsRealLookingCardValuesBeforePersistenceOrProviderCalls() {
        assertThrows(IllegalArgumentException.class,
                () -> service.topUp(CUSTOMER, AMOUNT, "key-5", "4111111111111111", ACTOR));
        verify(wallet, never()).reserveCardTopUp(any());
        verify(provider, never()).charge(any());
    }

    private CardFundingReservation reservation(boolean created, CardFundingStatus status) {
        return new CardFundingReservation(UUID.randomUUID(), WALLET, reference, status, created);
    }
}
