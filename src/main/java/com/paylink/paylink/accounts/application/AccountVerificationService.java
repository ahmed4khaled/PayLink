package com.paylink.paylink.accounts.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.AccountVerificationEventEntity;
import com.paylink.paylink.accounts.infrastructure.AccountVerificationEventRepository;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractValues;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Admin-only, audited BASIC-to-VERIFIED transition. Disabled until D15/AQ-02 receives TA confirmation. */
@Service
@Lazy
@ConditionalOnProperty(prefix = "paylink.accounts.verification", name = "admin-approval-enabled",
        havingValue = "true")
public class AccountVerificationService {
    private static final String SOURCE = "ACCOUNTS";
    private final AccountRepository accounts;
    private final AccountVerificationEventRepository events;
    private final AuditPort audit;
    private final Clock clock;

    public AccountVerificationService(AccountRepository accounts, AccountVerificationEventRepository events,
            AuditPort audit, Clock clock) {
        this.accounts = Objects.requireNonNull(accounts);
        this.events = Objects.requireNonNull(events);
        this.audit = Objects.requireNonNull(audit);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public VerificationResult verify(UUID targetAccountId, String evidenceReference, ActorContext actor) {
        ContractValues.id(targetAccountId);
        ContractValues.token(evidenceReference, 128);
        var administrator = requireAdmin(actor);
        var target = accounts.lockById(targetAccountId)
                .orElseThrow(() -> new NoSuchElementException("Account not found: " + targetAccountId));
        if (administrator.accountId().value().equals(targetAccountId)) {
            throw new SecurityException("An administrator cannot verify their own account");
        }
        if (target.role() != AccountRole.CUSTOMER) {
            throw new IllegalArgumentException("Only customer accounts can be verified");
        }

        var existing = events.findByAccountId(targetAccountId).orElse(null);
        if (target.verificationLevel() == VerificationLevel.VERIFIED) {
            if (existing == null) {
                throw new IllegalStateException("Verified account is missing its verification evidence event");
            }
            if (!existing.evidenceReference().equals(evidenceReference)) {
                throw new VerificationConflictException(targetAccountId);
            }
            return result(target, existing, false);
        }
        if (existing != null) {
            throw new IllegalStateException("Basic account already has a verification event");
        }

        Instant verifiedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        target.verify();
        UUID eventId = UUID.randomUUID();
        var event = new AccountVerificationEventEntity(eventId, targetAccountId, evidenceReference,
                verifiedAt, administrator.accountId().value());
        events.saveAndFlush(event);
        audit.append(new AuditFact(eventId, administrator, "ACCOUNT_VERIFIED", "BASIC_TO_VERIFIED",
                verifiedAt, SOURCE, eventId.toString(), Optional.empty()));
        return result(target, event, true);
    }

    private Authenticated requireAdmin(ActorContext actor) {
        if (!(Objects.requireNonNull(actor) instanceof Authenticated authenticated)
                || authenticated.role() != AccountRole.ADMIN) {
            throw new SecurityException("Authenticated ADMIN actor required");
        }
        var persisted = accounts.lockById(authenticated.accountId().value())
                .orElseThrow(() -> new SecurityException("Administrator account does not exist"));
        if (persisted.role() != AccountRole.ADMIN) {
            throw new SecurityException("Persisted ADMIN role required");
        }
        return authenticated;
    }

    private static VerificationResult result(AccountEntity account, AccountVerificationEventEntity event,
            boolean changed) {
        return new VerificationResult(account.accountId().value(), account.verificationLevel(),
                new VerificationEvidence(event.id(), event.evidenceReference(), event.verifiedAt(),
                        event.verifiedByAccountId()), changed);
    }

    public record VerificationEvidence(UUID eventId, String evidenceReference, Instant verifiedAt,
            UUID verifiedByAccountId) { }

    public record VerificationResult(UUID accountId, VerificationLevel verificationLevel,
            VerificationEvidence evidence, boolean changed) { }

    public static final class VerificationConflictException extends IllegalStateException {
        public VerificationConflictException(UUID accountId) {
            super("Account already has a different verification record: " + accountId);
        }
    }
}
