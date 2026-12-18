package com.paylink.paylink.wallet.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.integration.api.CardProviderPort;
import com.paylink.paylink.integration.api.CardProviderPort.CardChargeRequest;
import com.paylink.paylink.integration.api.CardProviderPort.CardProviderResult;
import com.paylink.paylink.integration.api.CardProviderPort.Outcome;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingReservation;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingStatus;
import com.paylink.paylink.wallet.api.WalletPort.CardTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import org.springframework.stereotype.Service;

/** Orchestrates durable Wallet intent, provider I/O and confirmed-only Wallet posting. */
@Service
public final class CardFundingService {
    private static final Pattern TEST_CARD_REFERENCE = Pattern.compile("test_[A-Za-z0-9._:-]{1,120}");

    private final WalletPort wallet;
    private final CardProviderPort provider;

    public CardFundingService(WalletPort wallet, CardProviderPort provider) {
        this.wallet = Objects.requireNonNull(wallet);
        this.provider = Objects.requireNonNull(provider);
    }

    /** Actor identity is supplied by trusted server orchestration; wallet/account IDs are never client selected. */
    public CardFundingResult topUp(AccountId customer, Money amount, String idempotencyKey,
            String syntheticCardReference, Authenticated actor) {
        Objects.requireNonNull(customer);
        Objects.requireNonNull(amount);
        Objects.requireNonNull(actor);
        if (!TEST_CARD_REFERENCE.matcher(Objects.requireNonNull(syntheticCardReference)).matches()) {
            throw new IllegalArgumentException("Only synthetic test card references are accepted by this mock flow");
        }
        var merchantReference = "card-" + UUID.randomUUID();
        var reservation = wallet.reserveCardTopUp(new CardTopUpCommand(customer, amount, idempotencyKey,
                merchantReference, fingerprint(syntheticCardReference), actor));

        if (reservation.status() == CardFundingStatus.CONFIRMED) {
            return confirmed(reservation, customer, amount, actor, null, true);
        }
        if (reservation.status() == CardFundingStatus.DECLINED) {
            return result(reservation, CardFundingStatus.DECLINED, null, true);
        }

        CardProviderResult outcome;
        if (reservation.created()) {
            outcome = safeCharge(reservation, amount, syntheticCardReference);
        } else {
            outcome = safeLookup(reservation.merchantReference());
            if (outcome.outcome() == Outcome.NOT_FOUND) {
                // The provider contract atomically deduplicates the same merchant reference and payload.
                outcome = safeCharge(reservation, amount, syntheticCardReference);
            }
        }

        return switch (outcome.outcome()) {
            case CONFIRMED -> confirmed(reservation, customer, amount, actor,
                    outcome.providerTransactionReference(), !reservation.created());
            case DECLINED -> declined(reservation, actor);
            case UNKNOWN, NOT_FOUND -> uncertain(reservation, actor);
        };
    }

    private CardFundingResult confirmed(CardFundingReservation reservation, AccountId customer, Money amount,
            Authenticated actor, String providerReference, boolean replay) {
        var posted = wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(customer, reservation.walletId(),
                amount, reservation.merchantReference(), providerReference, actor));
        return new CardFundingResult(CardFundingStatus.CONFIRMED, posted.topUpId(), reservation.walletId(),
                reservation.merchantReference(), posted.movement().value(), replay || posted.replay());
    }

    private CardFundingResult declined(CardFundingReservation reservation, Authenticated actor) {
        wallet.recordCardTopUpOutcome(reservation.merchantReference(), CardFundingStatus.DECLINED, actor);
        return result(reservation, CardFundingStatus.DECLINED, null, !reservation.created());
    }

    private CardFundingResult uncertain(CardFundingReservation reservation, Authenticated actor) {
        wallet.recordCardTopUpOutcome(reservation.merchantReference(), CardFundingStatus.UNKNOWN, actor);
        return result(reservation, CardFundingStatus.UNKNOWN, null, !reservation.created());
    }

    private CardProviderResult safeCharge(CardFundingReservation reservation, Money amount, String cardReference) {
        try {
            return provider.charge(new CardChargeRequest(reservation.merchantReference(), amount.amount(),
                    cardReference));
        } catch (RuntimeException exception) {
            return new CardProviderResult(Outcome.UNKNOWN, null, "provider-outcome-unknown");
        }
    }

    private CardProviderResult safeLookup(String merchantReference) {
        try {
            return provider.lookup(merchantReference);
        } catch (RuntimeException exception) {
            return new CardProviderResult(Outcome.UNKNOWN, null, "status-unavailable");
        }
    }

    private static CardFundingResult result(CardFundingReservation reservation, CardFundingStatus status,
            UUID movementId, boolean replay) {
        return new CardFundingResult(status, reservation.topUpId(), reservation.walletId(),
                reservation.merchantReference(), movementId, replay);
    }

    private static String fingerprint(String value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    public record CardFundingResult(CardFundingStatus status, UUID topUpId,
            com.paylink.paylink.shared.ContractIds.WalletId walletId, String merchantReference,
            UUID movementId, boolean replay) {
        public CardFundingResult {
            Objects.requireNonNull(status);
            Objects.requireNonNull(topUpId);
            Objects.requireNonNull(walletId);
            Objects.requireNonNull(merchantReference);
        }
    }
}
