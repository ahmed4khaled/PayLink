package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.BalanceView;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpResult;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingReservation;
import com.paylink.paylink.wallet.api.WalletPort.CardFundingStatus;
import com.paylink.paylink.wallet.api.WalletPort.CardTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.CommissionPosting;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.HoldResult;
import com.paylink.paylink.wallet.api.WalletPort.InsufficientFunds;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import com.paylink.paylink.wallet.api.WalletPort.MovementCursor;
import com.paylink.paylink.wallet.api.WalletPort.MovementHistoryPage;
import com.paylink.paylink.wallet.api.WalletPort.MovementKind;
import com.paylink.paylink.wallet.api.WalletPort.WalletMovement;
import com.paylink.paylink.wallet.api.WalletPort.ReleaseCommand;
import com.paylink.paylink.wallet.api.WalletPort.TopUpResult;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** JPA-backed, append-only double-entry wallet posting adapter. */
@Repository
@Lazy
@Transactional
class JpaWalletPort implements WalletPort {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final String FEE_INCOME_CODE = "FEE_INCOME";
    private static final int SCALE = 2;

    private final WalletRepository wallets;
    private final LedgerAccountRepository ledgerAccounts;
    private final FinancialMovementRepository movements;
    private final LedgerEntryRepository entries;
    private final TopUpRepository topUps;
    private final CommissionAwardRepository awards;
    private final AuditPort audit;
    private final Clock clock;
    private final WalletHistoryRepository history;

    JpaWalletPort(WalletRepository wallets, LedgerAccountRepository ledgerAccounts,
            FinancialMovementRepository movements, LedgerEntryRepository entries, TopUpRepository topUps,
            CommissionAwardRepository awards, AuditPort audit, Clock clock, WalletHistoryRepository history) {
        this.wallets = wallets;
        this.ledgerAccounts = ledgerAccounts;
        this.movements = movements;
        this.entries = entries;
        this.topUps = topUps;
        this.awards = awards;
        this.audit = audit;
        this.clock = clock;
        this.history = history;
    }

    @Override
    @Transactional(readOnly = true)
    public BalanceView balance(WalletId walletId) {
        Objects.requireNonNull(walletId);
        requireWallet(walletId.value());
        var available = amount(entries.balance(walletId.value(), LedgerAccountEntity.Kind.AVAILABLE));
        var held = amount(entries.balance(walletId.value(), LedgerAccountEntity.Kind.HELD));
        return new BalanceView(walletId, new Money(available, EGP), new Money(held, EGP));
    }

    @Override
    @Transactional(readOnly = true)
    public BalanceView balanceForActor(Authenticated actor) {
        var wallet = walletForActor(actor);
        return balance(new WalletId(wallet.id()));
    }

    @Override
    @Transactional(readOnly = true)
    public MovementHistoryPage movementHistory(Authenticated actor, Optional<MovementCursor> before, int limit) {
        Objects.requireNonNull(before);
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("History page size must be from 1 through 100");
        }
        var wallet = walletForActor(actor);
        var rows = history.findPage(wallet.id(), before, limit + 1);
        boolean hasMore = rows.size() > limit;
        var pageRows = hasMore ? rows.subList(0, limit) : rows;
        var movements = pageRows.stream().map(row -> new WalletMovement(row.movementId(),
                MovementKind.valueOf(row.kind()), new Money(row.availableChange(), EGP),
                new Money(row.heldChange(), EGP), row.occurredAt())).toList();
        Optional<MovementCursor> next = hasMore && !pageRows.isEmpty()
                ? Optional.of(new MovementCursor(pageRows.getLast().occurredAt(), pageRows.getLast().movementId()))
                : Optional.empty();
        return new MovementHistoryPage(movements, next);
    }

    private WalletEntity walletForActor(Authenticated actor) {
        Objects.requireNonNull(actor);
        if (actor.role() != AccountRole.CUSTOMER && actor.role() != AccountRole.AGENT) {
            throw failure(WalletPort.Error.ACCOUNT_ROLE_MISMATCH);
        }
        return wallets.findByAccountId(actor.accountId().value())
                .orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<HoldId> findHoldByPaymentId(PaymentId paymentId) {
        Objects.requireNonNull(paymentId);
        return movements.findByPaymentIdAndKind(paymentId.value(), FinancialMovementEntity.Kind.HOLD)
                .map(movement -> new HoldId(movement.id()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public HoldResult hold(HoldCommand command) {
        Objects.requireNonNull(command);
        var wallet = lockWallet(command.walletId().value());
        requireOwner(wallet, command.payerId());
        var prior = movements.findByOperationKey(command.key().value());
        if (prior.isPresent()) {
            var movement = prior.orElseThrow();
            if (!sameHold(movement, command)) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            return new Held(new HoldId(movement.id()), new MovementRef(movement.id()));
        }

        var available = entries.balance(wallet.id(), LedgerAccountEntity.Kind.AVAILABLE);
        var total = command.principal().amount().add(command.fee().amount());
        if (available.compareTo(total) < 0) {
            return new InsufficientFunds();
        }
        var availableAccount = walletAccount(wallet.id(), LedgerAccountEntity.Kind.AVAILABLE);
        var heldAccount = walletAccount(wallet.id(), LedgerAccountEntity.Kind.HELD);
        var movement = new FinancialMovementEntity(UUID.randomUUID(), command.key().value(), wallet.id(),
                FinancialMovementEntity.Kind.HOLD, null, command.paymentId().value(), null,
                command.billerCode(), command.principal().amount(), command.fee().amount(), now());
        persistMovement(movement, List.of(
                line(movement, 1, availableAccount.id(), total.negate()),
                line(movement, 2, heldAccount.id(), command.principal().amount()),
                line(movement, 3, heldAccount.id(), command.fee().amount())));
        appendAudit(movement, command.actor(), "PAYMENT_FUNDS_HELD");
        return new Held(new HoldId(movement.id()), new MovementRef(movement.id()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MovementRef capture(CaptureCommand command) {
        Objects.requireNonNull(command);
        var hold = requireHold(command.paymentId(), command.holdId());
        var wallet = lockWallet(hold.walletId());
        var prior = movements.findByOperationKey(command.key().value());
        if (prior.isPresent()) {
            var movement = prior.orElseThrow();
            if (movement.kind() != FinancialMovementEntity.Kind.CAPTURE
                    || !command.paymentId().value().equals(movement.paymentId())
                    || !command.holdId().value().equals(movement.holdMovementId())) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            return new MovementRef(movement.id());
        }
        if (hasDisposition(hold.id())) {
            throw failure(WalletPort.Error.HOLD_ALREADY_DISPOSED);
        }
        var principal = hold.principalAmount();
        var fee = hold.feeAmount();
        var total = principal.add(fee);
        var heldAccount = walletAccount(wallet.id(), LedgerAccountEntity.Kind.HELD);
        var payable = billerPayable(hold.billerCode());
        var lines = new ArrayList<LedgerEntryEntity>();
        var movement = new FinancialMovementEntity(UUID.randomUUID(), command.key().value(), wallet.id(),
                FinancialMovementEntity.Kind.CAPTURE, null, command.paymentId().value(), hold.id(), now());
        lines.add(line(movement, 1, heldAccount.id(), total.negate()));
        lines.add(line(movement, 2, payable.id(), principal));
        if (fee.signum() > 0) {
            var feeIncome = feeIncome();
            lines.add(line(movement, 3, feeIncome.id(), fee));
        }
        persistMovement(movement, lines);
        appendAudit(movement, command.actor(), "PAYMENT_CAPTURED");
        return new MovementRef(movement.id());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MovementRef release(ReleaseCommand command) {
        Objects.requireNonNull(command);
        var hold = requireHold(command.paymentId(), command.holdId());
        var wallet = lockWallet(hold.walletId());
        var prior = movements.findByOperationKey(command.key().value());
        if (prior.isPresent()) {
            var movement = prior.orElseThrow();
            if (movement.kind() != FinancialMovementEntity.Kind.RELEASE
                    || !command.paymentId().value().equals(movement.paymentId())
                    || !command.holdId().value().equals(movement.holdMovementId())) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            return new MovementRef(movement.id());
        }
        if (hasDisposition(hold.id())) {
            throw failure(WalletPort.Error.HOLD_ALREADY_DISPOSED);
        }
        var total = hold.principalAmount().add(hold.feeAmount());
        var availableAccount = walletAccount(wallet.id(), LedgerAccountEntity.Kind.AVAILABLE);
        var heldAccount = walletAccount(wallet.id(), LedgerAccountEntity.Kind.HELD);
        var movement = new FinancialMovementEntity(UUID.randomUUID(), command.key().value(), wallet.id(),
                FinancialMovementEntity.Kind.RELEASE, null, command.paymentId().value(), hold.id(), now());
        persistMovement(movement, List.of(
                line(movement, 1, heldAccount.id(), total.negate()),
                line(movement, 2, availableAccount.id(), total)));
        appendAudit(movement, command.actor(), "PAYMENT_FUNDS_RELEASED");
        return new MovementRef(movement.id());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public MovementRef creditCommission(CommissionPosting posting) {
        Objects.requireNonNull(posting);
        if (posting.actor() instanceof Authenticated actor
                && (!actor.accountId().equals(posting.agentPayerId()) || actor.role() != AccountRole.AGENT)) {
            throw failure(WalletPort.Error.COMMISSION_INELIGIBLE);
        }
        var wallet = lockWallet(posting.walletId().value());
        requireOwner(wallet, posting.agentPayerId());
        var existingAward = awards.findById(posting.paymentId().value());
        var prior = movements.findByOperationKey(posting.key().value());
        if (prior.isPresent()) {
            var movement = prior.orElseThrow();
            if (movement.kind() != FinancialMovementEntity.Kind.COMMISSION
                    || !posting.paymentId().value().equals(movement.paymentId())
                    || existingAward.isEmpty()
                    || !existingAward.orElseThrow().movementId().equals(movement.id())
                    || !existingAward.orElseThrow().agentWalletId().equals(wallet.id())
                    || existingAward.orElseThrow().amount().compareTo(posting.amount().amount()) != 0) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            return new MovementRef(movement.id());
        }
        if (existingAward.isPresent()) {
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
        var available = walletAccount(wallet.id(), LedgerAccountEntity.Kind.AVAILABLE);
        var feeIncome = feeIncome();
        var movement = new FinancialMovementEntity(UUID.randomUUID(), posting.key().value(), wallet.id(),
                FinancialMovementEntity.Kind.COMMISSION, null, posting.paymentId().value(), null, now());
        persistMovement(movement, List.of(
                line(movement, 1, feeIncome.id(), posting.amount().amount().negate()),
                line(movement, 2, available.id(), posting.amount().amount())));
        awards.saveAndFlush(new CommissionAwardEntity(posting.paymentId().value(), wallet.id(), movement.id(),
                posting.amount().amount(), movement.occurredAt()));
        appendAudit(movement, posting.actor(), "AGENT_COMMISSION_CREDITED");
        return new MovementRef(movement.id());
    }

    @Override
    public CashTopUpResult cashTopUp(CashTopUpCommand command) {
        Objects.requireNonNull(command);
        if (command.actor().role() != AccountRole.AGENT) {
            throw failure(WalletPort.Error.ACCOUNT_ROLE_MISMATCH);
        }
        var source = wallets.findByAccountId(command.agentAccountId().value())
                .orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
        var destination = wallets.findByAccountId(command.customerAccountId().value())
                .orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
        var prior = topUps.findBySourceAgentWalletIdAndTransferKey(source.id(), command.transferKey());
        if (prior.isPresent()) {
            return replayCashTopUp(prior.orElseThrow(), source, destination, command);
        }
        var locked = wallets.lockWallets(List.of(source.id(), destination.id()));
        if (locked.size() != 2) {
            throw failure(WalletPort.Error.WALLET_NOT_FOUND);
        }
        var currentSource = locked.stream().filter(item -> item.id().equals(source.id())).findFirst().orElseThrow();
        var currentDestination = locked.stream().filter(item -> item.id().equals(destination.id()))
                .findFirst().orElseThrow();
        prior = topUps.findBySourceAgentWalletIdAndTransferKey(source.id(), command.transferKey());
        if (prior.isPresent()) {
            return replayCashTopUp(prior.orElseThrow(), currentSource, currentDestination, command);
        }
        var balance = entries.balance(currentSource.id(), LedgerAccountEntity.Kind.AVAILABLE);
        if (balance.compareTo(command.amount().amount()) < 0) {
            throw failure(WalletPort.Error.INSUFFICIENT_FUNDS);
        }
        var topUpId = UUID.randomUUID();
        var occurredAt = now();
        var topUp = new TopUpEntity(topUpId, currentDestination.id(), currentSource.id(),
                TopUpEntity.Kind.CASH_TOP_UP, null, command.transferKey(), command.amount().amount(),
                TopUpEntity.Status.CONFIRMED, occurredAt);
        topUps.saveAndFlush(topUp);
        var movementId = UUID.randomUUID();
        var movement = new FinancialMovementEntity(movementId,
                cashOperationKey(currentSource.id(), command.transferKey()), currentDestination.id(),
                FinancialMovementEntity.Kind.CASH_TOP_UP, topUpId, null, null, occurredAt);
        var sourceAvailable = walletAccount(currentSource.id(), LedgerAccountEntity.Kind.AVAILABLE);
        var destinationAvailable = walletAccount(currentDestination.id(), LedgerAccountEntity.Kind.AVAILABLE);
        persistMovement(movement, List.of(
                line(movement, 1, sourceAvailable.id(), command.amount().amount().negate()),
                line(movement, 2, destinationAvailable.id(), command.amount().amount())));
        appendAudit(movement, command.actor(), "AGENT_CASH_TOP_UP_TRANSFERRED");
        return new CashTopUpResult(topUpId, new WalletId(currentSource.id()),
                new WalletId(currentDestination.id()), new MovementRef(movementId), false);
    }

    @Override
    public TopUpResult creditConfirmedCardTopUp(ConfirmedCardTopUpCommand command) {
        Objects.requireNonNull(command);
        if (command.actor().role() != AccountRole.CUSTOMER) {
            throw failure(WalletPort.Error.ACCOUNT_ROLE_MISMATCH);
        }
        var wallet = lockWallet(command.walletId().value());
        requireOwner(wallet, command.customerAccountId());
        var clearing = ledgerAccounts.lockSystemAccount("CARD_CLEARING")
                .orElseThrow(() -> new IllegalStateException("Required CARD_CLEARING account is missing"));
        var prior = topUps.lockByMerchantReference(command.merchantReference());
        if (prior.isPresent()) {
            var existing = prior.orElseThrow();
            requireMatchingCardTopUp(existing, wallet, command);
            if (existing.status() == TopUpEntity.Status.CONFIRMED) {
                return replayCardTopUp(existing, wallet, command);
            }
            if (existing.status() == TopUpEntity.Status.DECLINED) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            var savedProviderReference = existing.providerTransactionReference();
            if (savedProviderReference != null && command.providerTransactionReference() != null
                    && !savedProviderReference.equals(command.providerTransactionReference())) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            if (savedProviderReference == null) {
                existing.setProviderTransactionReference(command.providerTransactionReference());
            }
            existing.setStatus(TopUpEntity.Status.CONFIRMED);
            topUps.saveAndFlush(existing);
            return postCardCredit(existing, wallet, command, clearing);
        }

        var topUpId = UUID.randomUUID();
        var occurredAt = now();
        var topUp = new TopUpEntity(topUpId, wallet.id(), null, TopUpEntity.Kind.CARD_TOP_UP,
                command.merchantReference(), null, command.amount().amount(), TopUpEntity.Status.CONFIRMED,
                occurredAt);
        topUp.setProviderTransactionReference(command.providerTransactionReference());
        topUps.saveAndFlush(topUp);
        return postCardCredit(topUp, wallet, command, clearing);
    }

    @Override
    public CardFundingReservation reserveCardTopUp(CardTopUpCommand command) {
        Objects.requireNonNull(command);
        if (command.actor().role() != AccountRole.CUSTOMER) {
            throw failure(WalletPort.Error.ACCOUNT_ROLE_MISMATCH);
        }
        var found = wallets.findByAccountId(command.customerAccountId().value())
                .orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
        var wallet = lockWallet(found.id());
        requireOwner(wallet, command.customerAccountId());
        var prior = topUps.findByDestinationWalletIdAndIdempotencyKey(wallet.id(), command.idempotencyKey());
        if (prior.isPresent()) {
            var existing = prior.orElseThrow();
            if (existing.kind() != TopUpEntity.Kind.CARD_TOP_UP
                    || existing.amount().compareTo(command.amount().amount()) != 0
                    || !Objects.equals(existing.cardReferenceFingerprint(), command.cardReferenceFingerprint())) {
                throw failure(WalletPort.Error.OPERATION_CONFLICT);
            }
            return reservation(existing, wallet, false);
        }
        var record = new TopUpEntity(UUID.randomUUID(), wallet.id(), TopUpEntity.Kind.CARD_TOP_UP,
                command.merchantReference(), command.idempotencyKey(), command.cardReferenceFingerprint(),
                command.amount().amount(),
                TopUpEntity.Status.PENDING, now());
        topUps.saveAndFlush(record);
        return reservation(record, wallet, true);
    }

    @Override
    public void recordCardTopUpOutcome(String merchantReference, CardFundingStatus status, Authenticated actor) {
        Objects.requireNonNull(merchantReference);
        Objects.requireNonNull(status);
        Objects.requireNonNull(actor);
        if (actor.role() != AccountRole.CUSTOMER) {
            throw failure(WalletPort.Error.ACCOUNT_ROLE_MISMATCH);
        }
        if (status != CardFundingStatus.UNKNOWN && status != CardFundingStatus.DECLINED) {
            throw new IllegalArgumentException("Only non-credit provider outcomes can be recorded here");
        }
        var topUp = topUps.lockByMerchantReference(merchantReference)
                .orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
        if (topUp.kind() != TopUpEntity.Kind.CARD_TOP_UP) {
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
        var destination = requireWallet(topUp.destinationWalletId());
        requireOwner(destination, actor.accountId());
        if (topUp.status() == TopUpEntity.Status.CONFIRMED) {
            if (status == CardFundingStatus.UNKNOWN) {
                return;
            }
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
        if (topUp.status() == TopUpEntity.Status.DECLINED) {
            return;
        }
        var nextStatus = status == CardFundingStatus.UNKNOWN ? TopUpEntity.Status.UNKNOWN : TopUpEntity.Status.DECLINED;
        if (topUp.status() == nextStatus) {
            return;
        }
        topUp.setStatus(nextStatus);
        topUps.saveAndFlush(topUp);
        appendTopUpAudit(topUp, actor, status == CardFundingStatus.UNKNOWN
                ? "CARD_TOP_UP_OUTCOME_UNKNOWN" : "CARD_TOP_UP_DECLINED");
    }

    private TopUpResult postCardCredit(TopUpEntity topUp, WalletEntity wallet, ConfirmedCardTopUpCommand command,
            LedgerAccountEntity clearing) {
        var movement = new FinancialMovementEntity(UUID.randomUUID(), cardOperationKey(command.merchantReference()),
                wallet.id(), FinancialMovementEntity.Kind.CARD_TOP_UP, topUp.id(), null, null, now());
        var available = walletAccount(wallet.id(), LedgerAccountEntity.Kind.AVAILABLE);
        persistMovement(movement, List.of(
                line(movement, 1, clearing.id(), command.amount().amount().negate()),
                line(movement, 2, available.id(), command.amount().amount())));
        appendAudit(movement, command.actor(), "CARD_TOP_UP_CONFIRMED");
        return new TopUpResult(topUp.id(), new WalletId(wallet.id()), new MovementRef(movement.id()), false);
    }

    private static void requireMatchingCardTopUp(TopUpEntity topUp, WalletEntity wallet,
            ConfirmedCardTopUpCommand command) {
        if (topUp.kind() != TopUpEntity.Kind.CARD_TOP_UP
                || !topUp.destinationWalletId().equals(wallet.id())
                || !topUp.merchantReference().equals(command.merchantReference())
                || topUp.amount().compareTo(command.amount().amount()) != 0) {
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
    }

    private static CardFundingReservation reservation(TopUpEntity topUp, WalletEntity wallet, boolean created) {
        return new CardFundingReservation(topUp.id(), new WalletId(wallet.id()), topUp.merchantReference(),
                CardFundingStatus.valueOf(topUp.status().name()), created);
    }

    private TopUpResult replayCardTopUp(TopUpEntity prior, WalletEntity wallet,
            ConfirmedCardTopUpCommand command) {
        if (prior.kind() != TopUpEntity.Kind.CARD_TOP_UP
                || !prior.destinationWalletId().equals(wallet.id())
                || prior.amount().compareTo(command.amount().amount()) != 0
                || prior.status() != TopUpEntity.Status.CONFIRMED) {
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
        var movement = movements.findByTopUpIdAndKind(prior.id(), FinancialMovementEntity.Kind.CARD_TOP_UP)
                .orElseThrow(() -> new IllegalStateException("Confirmed card top-up has no ledger movement"));
        return new TopUpResult(prior.id(), new WalletId(wallet.id()), new MovementRef(movement.id()), true);
    }

    private CashTopUpResult replayCashTopUp(TopUpEntity prior, WalletEntity source, WalletEntity destination,
            CashTopUpCommand command) {
        if (prior.kind() != TopUpEntity.Kind.CASH_TOP_UP
                || !prior.sourceAgentWalletId().equals(source.id())
                || !prior.destinationWalletId().equals(destination.id())
                || prior.amount().compareTo(command.amount().amount()) != 0
                || prior.status() != TopUpEntity.Status.CONFIRMED) {
            throw failure(WalletPort.Error.OPERATION_CONFLICT);
        }
        var movement = movements.findByTopUpIdAndKind(prior.id(), FinancialMovementEntity.Kind.CASH_TOP_UP)
                .orElseThrow(() -> new IllegalStateException("Confirmed cash top-up has no ledger movement"));
        return new CashTopUpResult(prior.id(), new WalletId(source.id()), new WalletId(destination.id()),
                new MovementRef(movement.id()), true);
    }

    private static String cardOperationKey(String merchantReference) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(
                    merchantReference.getBytes(StandardCharsets.UTF_8));
            return "card-top-up:" + java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static String cashOperationKey(UUID sourceWalletId, String transferKey) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(
                    (sourceWalletId + ":" + transferKey).getBytes(StandardCharsets.UTF_8));
            return "cash-top-up:" + java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private FinancialMovementEntity requireHold(PaymentId paymentId, HoldId holdId) {
        var hold = movements.findById(holdId.value()).orElseThrow(() -> failure(WalletPort.Error.HOLD_NOT_FOUND));
        if (hold.kind() != FinancialMovementEntity.Kind.HOLD
                || !paymentId.value().equals(hold.paymentId()) || hold.principalAmount() == null
                || hold.feeAmount() == null) {
            throw failure(WalletPort.Error.HOLD_NOT_FOUND);
        }
        return hold;
    }

    private boolean hasDisposition(UUID holdId) {
        return movements.findByHoldMovementIdAndKind(holdId, FinancialMovementEntity.Kind.CAPTURE).isPresent()
                || movements.findByHoldMovementIdAndKind(holdId, FinancialMovementEntity.Kind.RELEASE).isPresent();
    }

    private boolean sameHold(FinancialMovementEntity movement, HoldCommand command) {
        return movement.kind() == FinancialMovementEntity.Kind.HOLD
                && command.paymentId().value().equals(movement.paymentId())
                && command.walletId().value().equals(movement.walletId())
                && command.billerCode().equals(movement.billerCode())
                && command.principal().amount().compareTo(movement.principalAmount()) == 0
                && command.fee().amount().compareTo(movement.feeAmount()) == 0;
    }

    private WalletEntity lockWallet(UUID id) {
        return wallets.lockById(id).orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
    }

    private WalletEntity requireWallet(UUID id) {
        return wallets.findById(id).orElseThrow(() -> failure(WalletPort.Error.WALLET_NOT_FOUND));
    }

    private static void requireOwner(WalletEntity wallet, AccountId accountId) {
        if (!wallet.accountId().equals(accountId.value())) {
            throw failure(WalletPort.Error.OWNERSHIP_MISMATCH);
        }
    }

    private LedgerAccountEntity walletAccount(UUID walletId, LedgerAccountEntity.Kind kind) {
        return ledgerAccounts.findByWalletIdAndKind(walletId, kind)
                .orElseThrow(() -> new IllegalStateException("Wallet ledger bucket is missing: " + kind));
    }

    private LedgerAccountEntity billerPayable(String billerCode) {
        var code = "BILLER_PAYABLE." + UUID.nameUUIDFromBytes(billerCode.getBytes(StandardCharsets.UTF_8));
        var existing = ledgerAccounts.findBySystemCodeAndKind(code, LedgerAccountEntity.Kind.BILLER_PAYABLE);
        if (existing.isPresent()) {
            return existing.orElseThrow();
        }
        // Serialize only first-use creation. Re-read after acquiring the shared creation lock.
        ledgerAccounts.lockSystemAccount(FEE_INCOME_CODE)
                .orElseThrow(() -> new IllegalStateException("Required FEE_INCOME account is missing"));
        return ledgerAccounts.findBySystemCodeAndKind(code, LedgerAccountEntity.Kind.BILLER_PAYABLE)
                .orElseGet(() -> ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null,
                        LedgerAccountEntity.Kind.BILLER_PAYABLE, code)));
    }

    private LedgerAccountEntity feeIncome() {
        // The bucket identity is immutable. Postings append entries, never read-modify-write a shared balance.
        return ledgerAccounts.findBySystemCodeAndKind(FEE_INCOME_CODE, LedgerAccountEntity.Kind.FEE_INCOME)
                .orElseThrow(() -> new IllegalStateException("Required FEE_INCOME account is missing"));
    }

    private void persistMovement(FinancialMovementEntity movement, List<LedgerEntryEntity> lines) {
        movements.saveAndFlush(movement);
        entries.saveAllAndFlush(lines);
        movement.finalizePosting();
        movements.saveAndFlush(movement);
    }

    private static LedgerEntryEntity line(FinancialMovementEntity movement, int number,
            UUID accountId, BigDecimal signedAmount) {
        return new LedgerEntryEntity(movement.id(), number, accountId,
                signedAmount.setScale(SCALE));
    }

    private void appendAudit(FinancialMovementEntity movement, ActorContext actor, String action) {
        audit.append(new AuditFact(UUID.randomUUID(), actor, action, action, movement.occurredAt(), "WALLET",
                movement.id().toString(), Optional.of(movement.id())));
    }

    private void appendTopUpAudit(TopUpEntity topUp, Authenticated actor, String action) {
        audit.append(new AuditFact(UUID.randomUUID(), actor, action, action, now(), "WALLET",
                topUp.id().toString(), Optional.empty()));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static BigDecimal amount(BigDecimal value) {
        return Objects.requireNonNull(value).setScale(SCALE);
    }

    private static WalletPort.WalletFailure failure(WalletPort.Error error) {
        return new WalletPort.WalletFailure(error);
    }
}
