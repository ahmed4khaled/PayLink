package com.paylink.paylink.wallet.infrastructure;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "financial_movements")
class FinancialMovementEntity {
    @Id
    @Column(name = "movement_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "operation_key", nullable = false, updatable = false, length = 128)
    private String operationKey;

    @Column(name = "wallet_id", nullable = false, updatable = false)
    private UUID walletId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private Kind kind;

    @Column(name = "top_up_id", updatable = false)
    private UUID topUpId;

    @Column(name = "payment_id", updatable = false)
    private UUID paymentId;

    @Column(name = "hold_movement_id", updatable = false)
    private UUID holdMovementId;

    @Column(name = "biller_code", updatable = false, length = 64)
    private String billerCode;

    @Column(name = "principal_amount", precision = 18, scale = 2, updatable = false)
    private BigDecimal principalAmount;

    @Column(name = "fee_amount", precision = 18, scale = 2, updatable = false)
    private BigDecimal feeAmount;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "finalized", nullable = false)
    private boolean finalized;

    protected FinancialMovementEntity() { }

    FinancialMovementEntity(UUID id, String operationKey, UUID walletId, Kind kind, UUID topUpId,
            UUID paymentId, UUID holdMovementId, Instant occurredAt) {
        this(id, operationKey, walletId, kind, topUpId, paymentId, holdMovementId, null, null, null, occurredAt);
    }

    FinancialMovementEntity(UUID id, String operationKey, UUID walletId, Kind kind, UUID topUpId,
            UUID paymentId, UUID holdMovementId, String billerCode, BigDecimal principalAmount,
            BigDecimal feeAmount, Instant occurredAt) {
        this.id = id;
        this.operationKey = operationKey;
        this.walletId = walletId;
        this.kind = kind;
        this.topUpId = topUpId;
        this.paymentId = paymentId;
        this.holdMovementId = holdMovementId;
        this.billerCode = billerCode;
        this.principalAmount = principalAmount;
        this.feeAmount = feeAmount;
        this.occurredAt = occurredAt;
    }

    UUID id() { return id; }

    String operationKey() { return operationKey; }

    UUID walletId() { return walletId; }

    Kind kind() { return kind; }

    UUID topUpId() { return topUpId; }

    UUID paymentId() { return paymentId; }

    UUID holdMovementId() { return holdMovementId; }

    String billerCode() { return billerCode; }

    BigDecimal principalAmount() { return principalAmount; }

    BigDecimal feeAmount() { return feeAmount; }

    Instant occurredAt() { return occurredAt; }

    void finalizePosting() { finalized = true; }

    enum Kind { CARD_TOP_UP, CASH_TOP_UP, HOLD, CAPTURE, RELEASE, COMMISSION }
}
