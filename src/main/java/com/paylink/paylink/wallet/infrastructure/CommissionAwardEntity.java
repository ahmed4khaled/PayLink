package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "commission_awards")
class CommissionAwardEntity {
    @Id
    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "agent_wallet_id", nullable = false, updatable = false)
    private UUID agentWalletId;

    @Column(name = "movement_id", nullable = false, updatable = false)
    private UUID movementId;

    @Column(name = "amount", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(name = "awarded_at", nullable = false, updatable = false)
    private Instant awardedAt;

    protected CommissionAwardEntity() { }

    CommissionAwardEntity(UUID paymentId, UUID agentWalletId, UUID movementId,
            BigDecimal amount, Instant awardedAt) {
        this.paymentId = paymentId;
        this.agentWalletId = agentWalletId;
        this.movementId = movementId;
        this.amount = amount;
        this.awardedAt = awardedAt;
    }

    UUID agentWalletId() { return agentWalletId; }

    UUID movementId() { return movementId; }

    BigDecimal amount() { return amount; }
}
