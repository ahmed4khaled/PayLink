package com.paylink.paylink.accounts.infrastructure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Immutable evidence for the one supported BASIC-to-VERIFIED transition. */
@Entity
@Table(name = "account_verification_events")
public class AccountVerificationEventEntity {
    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false, unique = true)
    private UUID accountId;

    @Column(name = "evidence_reference", nullable = false, updatable = false, length = 128)
    private String evidenceReference;

    @Column(name = "verified_at", nullable = false, updatable = false)
    private Instant verifiedAt;

    @Column(name = "verified_by_account_id", nullable = false, updatable = false)
    private UUID verifiedByAccountId;

    protected AccountVerificationEventEntity() { }

    public AccountVerificationEventEntity(UUID id, UUID accountId, String evidenceReference,
            Instant verifiedAt, UUID verifiedByAccountId) {
        this.id = Objects.requireNonNull(id);
        this.accountId = Objects.requireNonNull(accountId);
        this.evidenceReference = Objects.requireNonNull(evidenceReference);
        this.verifiedAt = Objects.requireNonNull(verifiedAt);
        this.verifiedByAccountId = Objects.requireNonNull(verifiedByAccountId);
    }

    public UUID id() { return id; }
    public UUID accountId() { return accountId; }
    public String evidenceReference() { return evidenceReference; }
    public Instant verifiedAt() { return verifiedAt; }
    public UUID verifiedByAccountId() { return verifiedByAccountId; }
}
