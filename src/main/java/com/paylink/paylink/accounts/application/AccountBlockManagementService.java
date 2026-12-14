package com.paylink.paylink.accounts.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.infrastructure.AccountBlockEntity;
import com.paylink.paylink.accounts.infrastructure.AccountBlockRepository;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort.VelocityBlockCommand;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractValues;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

/** Accounts-owned manual and velocity block lifecycle operations. */
@Service
@Lazy
public class AccountBlockManagementService implements AccountVelocityBlockPort {
    private static final String SOURCE = "ACCOUNTS";
    private final AccountRepository accounts;
    private final AccountBlockRepository blocks;
    private final AuditPort audit;
    private final Clock clock;

    public AccountBlockManagementService(AccountRepository accounts, AccountBlockRepository blocks,
            AuditPort audit, Clock clock) {
        this.accounts = accounts;
        this.blocks = blocks;
        this.audit = audit;
        this.clock = clock;
    }

    /** Accounts owns velocity persistence; the Payment admission transaction owns atomicity. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean createVelocityBlock(VelocityBlockCommand command) {
        Objects.requireNonNull(command);
        if (!(command.actor() instanceof Authenticated payer)
                || !payer.accountId().equals(command.accountId())) {
            throw new SecurityException("Velocity block actor must be the authenticated payer");
        }
        var persisted = accounts.lockById(command.accountId().value())
                .orElseThrow(() -> new NoSuchElementException("Account not found: " + command.accountId()));
        if (persisted.role() != payer.role()) {
            throw new SecurityException("Authenticated payer role does not match the persisted account");
        }
        if (accounts.hasActiveBlock(command.accountId().value())) {
            return false;
        }
        var startsAt = micros(command.attemptedAt());
        var expiresAt = micros(command.expiresAt());
        if (!expiresAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("Velocity block expiry must follow its database-time attempt");
        }
        var block = new AccountBlockEntity(UUID.randomUUID(), command.accountId().value(),
                AccountBlockEntity.Kind.VELOCITY, "VELOCITY_LIMIT_EXCEEDED", startsAt, expiresAt,
                command.accountId().value(), command.triggeringPaymentId().value().toString());
        blocks.saveAndFlush(block);
        appendAudit(payer, "ACCOUNT_VELOCITY_BLOCK_CREATED", "VELOCITY_LIMIT_EXCEEDED",
                block.id(), micros(clock.instant()));
        return true;
    }

    @Transactional
    public BlockView createManualBlock(CreateManualBlock command, ActorContext actor) {
        Objects.requireNonNull(command);
        var support = requireSupport(actor);
        accounts.lockById(command.accountId()).orElseThrow(
                () -> new NoSuchElementException("Account not found: " + command.accountId()));
        var now = now();
        var block = new AccountBlockEntity(UUID.randomUUID(), command.accountId(), AccountBlockEntity.Kind.MANUAL,
                command.reasonCode(), micros(command.startsAt()),
                command.expiresAt().map(AccountBlockManagementService::micros).orElse(null),
                support.accountId().value(), command.sourceReference().orElse(null));
        blocks.saveAndFlush(block);
        appendAudit(support, "ACCOUNT_BLOCK_CREATED", command.reasonCode(), block.id(), now);
        return view(block);
    }

    @Transactional(readOnly = true)
    public List<BlockView> history(UUID accountId, ActorContext actor) {
        ContractValues.id(accountId);
        requireSupport(actor);
        if (!accounts.existsById(accountId)) {
            throw new NoSuchElementException("Account not found: " + accountId);
        }
        return blocks.findByAccountIdOrderByCreatedAtDescIdDesc(accountId).stream()
                .map(AccountBlockManagementService::view).toList();
    }

    @Transactional
    public BlockView liftManualBlock(UUID accountId, UUID blockId, String reasonCode, ActorContext actor) {
        ContractValues.id(accountId);
        ContractValues.id(blockId);
        ContractValues.token(reasonCode, 64);
        var support = requireSupport(actor);
        accounts.lockById(accountId).orElseThrow(() -> new NoSuchElementException("Account not found: " + accountId));
        var block = blocks.lockByIdAndAccountId(blockId, accountId)
                .orElseThrow(() -> new NoSuchElementException("Block not found for account: " + blockId));
        if (block.kind() != AccountBlockEntity.Kind.MANUAL) {
            throw new IllegalArgumentException("Only manual blocks can be lifted by this operation");
        }
        if (block.liftedAt() != null) {
            throw new IllegalStateException("Block has already been lifted: " + blockId);
        }
        var now = now();
        if (now.isBefore(block.startsAt())) {
            throw new IllegalStateException("A future-effective block cannot be lifted before it starts");
        }
        block.lift(now, support.accountId().value(), reasonCode);
        blocks.saveAndFlush(block);
        appendAudit(support, "ACCOUNT_BLOCK_LIFTED", reasonCode, block.id(), now);
        return view(block);
    }

    private Authenticated requireSupport(ActorContext actor) {
        if (!(Objects.requireNonNull(actor) instanceof Authenticated authenticated)
                || authenticated.role() != AccountRole.SUPPORT) {
            throw new SecurityException("Authenticated SUPPORT actor required");
        }
        var persisted = accounts.findById(authenticated.accountId().value())
                .orElseThrow(() -> new SecurityException("Support actor account does not exist"));
        if (persisted.role() != AccountRole.SUPPORT) {
            throw new SecurityException("Persisted SUPPORT role required");
        }
        return authenticated;
    }

    private void appendAudit(Authenticated actor, String action, String reason, UUID blockId, Instant at) {
        audit.append(new AuditFact(UUID.randomUUID(), actor, action, reason, at, SOURCE, blockId.toString(),
                Optional.empty()));
    }

    private Instant now() {
        return micros(clock.instant());
    }

    private static Instant micros(Instant value) {
        return value.truncatedTo(ChronoUnit.MICROS);
    }

    private static BlockView view(AccountBlockEntity block) {
        return new BlockView(block.id(), block.accountId(), block.kind(), block.reasonCode(), block.startsAt(),
                Optional.ofNullable(block.expiresAt()), block.createdAt(),
                Optional.ofNullable(block.createdByAccountId()),
                Optional.ofNullable(block.liftedAt()), Optional.ofNullable(block.liftedByAccountId()),
                Optional.ofNullable(block.liftReasonCode()), Optional.ofNullable(block.sourceReference()));
    }

    public record CreateManualBlock(UUID accountId, String reasonCode, Instant startsAt,
            Optional<Instant> expiresAt, Optional<String> sourceReference) {
        public CreateManualBlock {
            ContractValues.id(accountId);
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(startsAt);
            Objects.requireNonNull(expiresAt);
            Objects.requireNonNull(sourceReference);
            expiresAt.ifPresent(expiry -> {
                if (!micros(expiry).isAfter(micros(startsAt))) {
                    throw new IllegalArgumentException("Block expiry must be after its start");
                }
            });
            sourceReference.ifPresent(reference -> ContractValues.token(reference, 128));
        }
    }

    public record BlockView(UUID blockId, UUID accountId, AccountBlockEntity.Kind kind, String reasonCode,
            Instant startsAt, Optional<Instant> expiresAt, Instant createdAt, Optional<UUID> createdByAccountId,
            Optional<Instant> liftedAt, Optional<UUID> liftedByAccountId, Optional<String> liftReasonCode,
            Optional<String> sourceReference) { }
}
