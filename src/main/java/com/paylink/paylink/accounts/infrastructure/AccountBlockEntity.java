package com.paylink.paylink.accounts.infrastructure;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "account_blocks")
public class AccountBlockEntity {
    @Id
    @Column(name = "block_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "starts_at", nullable = false, updatable = false)
    private Instant startsAt;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "lifted_at", updatable = false)
    private Instant liftedAt;

    protected AccountBlockEntity() {
    }
}
