package com.paylink.paylink.auth.infrastructure;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Mutable, account-scoped failed-login state. Updates are serialized by the Accounts row lock. */
@Entity
@Table(name = "login_failures")
public class LoginFailureEntity {
    @Id
    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected LoginFailureEntity() { }

    public LoginFailureEntity(UUID accountId, int failedAttempts, Instant lockedUntil, Instant updatedAt) {
        this.accountId = Objects.requireNonNull(accountId);
        setFailureState(failedAttempts, lockedUntil, updatedAt);
    }

    public UUID accountId() { return accountId; }
    public int failedAttempts() { return failedAttempts; }
    public Instant lockedUntil() { return lockedUntil; }
    public Instant updatedAt() { return updatedAt; }

    public void setFailureState(int attempts, Instant lockExpiry, Instant updated) {
        if (attempts < 1) {
            throw new IllegalArgumentException("Failed attempts must be positive");
        }
        this.failedAttempts = attempts;
        this.lockedUntil = lockExpiry;
        this.updatedAt = Objects.requireNonNull(updated);
    }
}
