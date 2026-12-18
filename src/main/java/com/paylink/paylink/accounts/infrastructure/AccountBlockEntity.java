package com.paylink.paylink.accounts.infrastructure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

@Entity
@Table(name = "account_blocks")
public class AccountBlockEntity {
    @Id
    @Column(name = "block_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16, updatable = false)
    private Kind kind;

    @Column(name = "reason_code", nullable = false, length = 64, updatable = false)
    private String reasonCode;

    @Column(name = "starts_at", nullable = false, updatable = false)
    private Instant startsAt;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "lifted_at")
    private Instant liftedAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by_account_id", updatable = false)
    private UUID createdByAccountId;

    @Column(name = "lifted_by_account_id")
    private UUID liftedByAccountId;

    @Column(name = "lift_reason_code", length = 64)
    private String liftReasonCode;

    @Column(name = "source_reference", length = 128, updatable = false)
    private String sourceReference;

    protected AccountBlockEntity() {
    }

    public AccountBlockEntity(UUID id, UUID accountId, Kind kind, String reasonCode, Instant startsAt,
            Instant expiresAt, UUID createdByAccountId, String sourceReference) {
        this.id = Objects.requireNonNull(id);
        this.accountId = Objects.requireNonNull(accountId);
        this.kind = Objects.requireNonNull(kind);
        this.reasonCode = Objects.requireNonNull(reasonCode);
        this.startsAt = Objects.requireNonNull(startsAt);
        this.expiresAt = expiresAt;
        this.createdByAccountId = Objects.requireNonNull(createdByAccountId);
        this.sourceReference = sourceReference;
    }

    public void lift(Instant at, UUID actorId, String reason) {
        this.liftedAt = Objects.requireNonNull(at);
        this.liftedByAccountId = Objects.requireNonNull(actorId);
        this.liftReasonCode = Objects.requireNonNull(reason);
    }

    public UUID id() { return id; }
    public UUID accountId() { return accountId; }
    public Kind kind() { return kind; }
    public String reasonCode() { return reasonCode; }
    public Instant startsAt() { return startsAt; }
    public Instant expiresAt() { return expiresAt; }
    public Instant liftedAt() { return liftedAt; }
    public Instant createdAt() { return createdAt; }
    public UUID createdByAccountId() { return createdByAccountId; }
    public UUID liftedByAccountId() { return liftedByAccountId; }
    public String liftReasonCode() { return liftReasonCode; }
    public String sourceReference() { return sourceReference; }

    public enum Kind { MANUAL, VELOCITY }
}
