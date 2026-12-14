package com.paylink.paylink.auth.infrastructure;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "login_sessions")
public class LoginSessionEntity {
    @Id
    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "token_digest", nullable = false, unique = true, updatable = false)
    private byte[] tokenDigest;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected LoginSessionEntity() { }

    public LoginSessionEntity(UUID id, AccountId accountId, byte[] tokenDigest, Instant now,
            Instant expiresAt) {
        this.id = id;
        this.accountId = accountId.value();
        this.tokenDigest = Arrays.copyOf(tokenDigest, tokenDigest.length);
        this.createdAt = now;
        this.lastActivityAt = now;
        this.expiresAt = expiresAt;
    }

    public UUID id() { return id; }
    public AccountId accountId() { return new AccountId(accountId); }
    public Instant expiresAt() { return expiresAt; }
    public Instant lastActivityAt() { return lastActivityAt; }
    public Instant revokedAt() { return revokedAt; }
    public byte[] tokenDigest() { return Arrays.copyOf(tokenDigest, tokenDigest.length); }
    public void touch(Instant now) { lastActivityAt = now; }
    public void revoke(Instant now) { if (revokedAt == null) { revokedAt = now; } }
}
