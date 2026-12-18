package com.paylink.paylink.wallet.api;

import java.util.Objects;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/**
 * Wallet-owned balance and payment postings. Posting joins the caller's transaction.
 * Required audit failure rolls back the unit of work. The actor is supplied by trusted server
 * orchestration for audit, and trace metadata is separate from financial operation material.
 */
public interface WalletPort {
    /** Returns ledger-derived balances. The caller checks read authorization. */
    BalanceView balance(WalletId walletId);

    /** Returns the authenticated customer's or agent's own ledger-derived balance. */
    BalanceView balanceForActor(ActorContext.Authenticated actor);

    /** Returns one authenticated owner's ordered ledger movement page. */
    MovementHistoryPage movementHistory(ActorContext.Authenticated actor, Optional<MovementCursor> before,
            int limit);

    /** Returns the original HOLD identity for a payment, including after capture or release. */
    Optional<HoldId> findHoldByPaymentId(PaymentId paymentId);

    /**
     * Holds principal plus fee from the payer's own wallet. Insufficient funds produces no posting.
     * A stable key with identical material returns the original hold and movement. Changed material
     * under that key conflicts.
     */
    HoldResult hold(HoldCommand command);

    /**
     * Captures the original hold using its stored payer wallet, amount split and biller.
     * A matching replay returns the original movement. Changed material conflicts. A released hold cannot be captured.
     */
    MovementRef capture(CaptureCommand command);

    /**
     * Restores the original held amount to its payer wallet after confirmed failure.
     * A matching replay returns the original movement. Changed material conflicts. A captured hold cannot be released.
     */
    MovementRef release(ReleaseCommand command);

    /**
     * Posts one positive award per eligible Agent payment in the capture transaction.
     * A matching replay returns the original movement. Changed material conflicts.
     */
    MovementRef creditCommission(CommissionPosting posting);

    /** Transfers an Agent's existing available funds to a Customer wallet atomically (D47). */
    CashTopUpResult cashTopUp(CashTopUpCommand command);

    /** Credits the Customer wallet after the card provider has confirmed funding. */
    TopUpResult creditConfirmedCardTopUp(ConfirmedCardTopUpCommand command);

    /** Durably reserves a customer card top-up before any provider call. */
    CardFundingReservation reserveCardTopUp(CardTopUpCommand command);

    /** Records an uncertain or declined provider result without creating a ledger movement. */
    void recordCardTopUpOutcome(String merchantReference, CardFundingStatus status,
            ActorContext.Authenticated actor);

    record CardTopUpCommand(AccountId customerAccountId, Money amount, String idempotencyKey,
            String merchantReference, String cardReferenceFingerprint, ActorContext.Authenticated actor) {
        public CardTopUpCommand {
            Objects.requireNonNull(customerAccountId);
            ContractValues.positiveEgp(amount);
            ContractValues.token(idempotencyKey, 128);
            ContractValues.token(merchantReference, 128);
            if (cardReferenceFingerprint == null || !cardReferenceFingerprint.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Card reference fingerprint must be SHA-256 hex");
            }
            Objects.requireNonNull(actor);
            if (!customerAccountId.equals(actor.accountId())) {
                throw new IllegalArgumentException("Card top-up customer must match the authenticated actor");
            }
        }
    }

    record CardFundingReservation(UUID topUpId, WalletId walletId, String merchantReference,
            CardFundingStatus status, boolean created) {
        public CardFundingReservation {
            ContractValues.id(topUpId);
            Objects.requireNonNull(walletId);
            ContractValues.token(merchantReference, 128);
            Objects.requireNonNull(status);
        }
    }

    enum CardFundingStatus { PENDING, CONFIRMED, DECLINED, UNKNOWN }

    record ConfirmedCardTopUpCommand(AccountId customerAccountId, WalletId walletId, Money amount,
            String merchantReference, String providerTransactionReference, ActorContext.Authenticated actor) {
        public ConfirmedCardTopUpCommand {
            Objects.requireNonNull(customerAccountId);
            Objects.requireNonNull(walletId);
            ContractValues.positiveEgp(amount);
            ContractValues.token(merchantReference, 128);
            if (providerTransactionReference != null) {
                ContractValues.token(providerTransactionReference, 128);
            }
            Objects.requireNonNull(actor);
            if (!customerAccountId.equals(actor.accountId())) {
                throw new IllegalArgumentException("Card top-up customer must match the authenticated actor");
            }
        }

        public ConfirmedCardTopUpCommand(AccountId customerAccountId, WalletId walletId, Money amount,
                String merchantReference, ActorContext.Authenticated actor) {
            this(customerAccountId, walletId, amount, merchantReference, null, actor);
        }
    }

    record TopUpResult(UUID topUpId, WalletId walletId, MovementRef movement, boolean replay) {
        public TopUpResult {
            ContractValues.id(topUpId);
            Objects.requireNonNull(walletId);
            Objects.requireNonNull(movement);
        }
    }

    record CashTopUpCommand(AccountId agentAccountId, AccountId customerAccountId, Money amount,
            String transferKey, ActorContext.Authenticated actor) {
        public CashTopUpCommand {
            Objects.requireNonNull(agentAccountId);
            Objects.requireNonNull(customerAccountId);
            ContractValues.positiveEgp(amount);
            ContractValues.token(transferKey, 128);
            Objects.requireNonNull(actor);
            if (agentAccountId.equals(customerAccountId) || !agentAccountId.equals(actor.accountId())) {
                throw new IllegalArgumentException(
                        "Cash top-up must transfer from the authenticated Agent to another account");
            }
        }
    }

    record CashTopUpResult(UUID topUpId, WalletId sourceWalletId, WalletId destinationWalletId,
            MovementRef movement, boolean replay) {
        public CashTopUpResult {
            ContractValues.id(topUpId);
            Objects.requireNonNull(sourceWalletId);
            Objects.requireNonNull(destinationWalletId);
            Objects.requireNonNull(movement);
        }
    }

    record HoldId(UUID value) {
        public HoldId {
            ContractValues.id(value);
        }
    }

    record MovementRef(UUID value) {
        public MovementRef {
            ContractValues.id(value);
        }
    }

    /** Identifies a financial operation independently of the client's payment idempotency key. */
    record OperationKey(String value) {
        public OperationKey {
            ContractValues.token(value, 128);
        }
    }

    record BalanceView(WalletId walletId, Money available, Money held) {
        public BalanceView {
            Objects.requireNonNull(walletId);
            ContractValues.egp(available);
            ContractValues.egp(held);
        }
    }

    record MovementCursor(Instant occurredAt, UUID movementId) {
        public MovementCursor {
            Objects.requireNonNull(occurredAt);
            ContractValues.id(movementId);
        }
    }

    record WalletMovement(UUID movementId, MovementKind kind, Money availableChange, Money heldChange,
            Instant occurredAt) {
        public WalletMovement {
            ContractValues.id(movementId);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(availableChange);
            Objects.requireNonNull(heldChange);
            Objects.requireNonNull(occurredAt);
        }
    }

    record MovementHistoryPage(List<WalletMovement> items, Optional<MovementCursor> nextCursor) {
        public MovementHistoryPage {
            items = List.copyOf(items);
            Objects.requireNonNull(nextCursor);
        }
    }

    enum MovementKind { CARD_TOP_UP, CASH_TOP_UP, HOLD, CAPTURE, RELEASE, COMMISSION }

    /** Uses the shared strong account identifier without depending on the Accounts module. */
    record HoldCommand(AccountId payerId, WalletId walletId, PaymentId paymentId,
            String billerCode, Money principal, Money fee, OperationKey key, ActorContext.Authenticated actor) {
        public HoldCommand {
            Objects.requireNonNull(payerId);
            Objects.requireNonNull(walletId);
            Objects.requireNonNull(paymentId);
            ContractValues.token(billerCode, 64);
            ContractValues.split(principal, fee);
            Objects.requireNonNull(key);
            Objects.requireNonNull(actor);
            if (!payerId.equals(actor.accountId())) {
                throw new IllegalArgumentException("Hold payer must match the authenticated actor");
            }
        }
    }

    sealed interface HoldResult permits Held, InsufficientFunds {
    }

    record Held(HoldId holdId, MovementRef movement) implements HoldResult {
        public Held {
            Objects.requireNonNull(holdId);
            Objects.requireNonNull(movement);
            if (!holdId.value().equals(movement.value())) {
                throw new IllegalArgumentException("Hold ID must reference its hold movement");
            }
        }
    }

    record InsufficientFunds() implements HoldResult {
    }

    record CaptureCommand(PaymentId paymentId, HoldId holdId, OperationKey key, ActorContext actor) {
        public CaptureCommand {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(holdId);
            Objects.requireNonNull(key);
            Objects.requireNonNull(actor);
        }
    }

    record ReleaseCommand(PaymentId paymentId, HoldId holdId, OperationKey key, ActorContext actor) {
        public ReleaseCommand {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(holdId);
            Objects.requireNonNull(key);
            Objects.requireNonNull(actor);
        }
    }

    /** Uses the shared strong account identifier without depending on the Accounts module. */
    record CommissionPosting(PaymentId paymentId, AccountId agentPayerId,
            WalletId walletId, Money amount, OperationKey key, ActorContext actor) {
        public CommissionPosting {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(agentPayerId);
            Objects.requireNonNull(walletId);
            ContractValues.positiveEgp(amount);
            Objects.requireNonNull(key);
            Objects.requireNonNull(actor);
        }
    }

    enum Error {
        WALLET_NOT_FOUND, OWNERSHIP_MISMATCH, HOLD_NOT_FOUND,
        OPERATION_CONFLICT, HOLD_ALREADY_DISPOSED, COMMISSION_INELIGIBLE,
        ACCOUNT_ROLE_MISMATCH, INSUFFICIENT_FUNDS
    }

    final class WalletFailure extends RuntimeException {
        private final Error error;

        public WalletFailure(Error error) {
            super(Objects.requireNonNull(error).name());
            this.error = error;
        }

        public Error error() {
            return error;
        }
    }
}
