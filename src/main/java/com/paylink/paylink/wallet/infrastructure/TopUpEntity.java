package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "top_ups")
class TopUpEntity {
    @Id
    @Column(name = "top_up_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "destination_wallet_id", nullable = false, updatable = false)
    private UUID destinationWalletId;

    @Column(name = "source_agent_wallet_id", updatable = false)
    private UUID sourceAgentWalletId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private Kind kind;

    @Column(name = "merchant_reference", updatable = false, length = 128)
    private String merchantReference;

    @Column(name = "idempotency_key", updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "card_reference_fingerprint", updatable = false, length = 64)
    private String cardReferenceFingerprint;

    @Column(name = "provider_transaction_reference", length = 128)
    private String providerTransactionReference;

    @Column(name = "transfer_key", updatable = false, length = 128)
    private String transferKey;

    @Column(name = "amount", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TopUpEntity() { }

    TopUpEntity(UUID id, UUID destinationWalletId, UUID sourceAgentWalletId, Kind kind,
            String merchantReference, String transferKey, BigDecimal amount, Status status, Instant createdAt) {
        this.id = id;
        this.destinationWalletId = destinationWalletId;
        this.sourceAgentWalletId = sourceAgentWalletId;
        this.kind = kind;
        this.merchantReference = merchantReference;
        this.transferKey = transferKey;
        this.amount = amount;
        this.status = status;
        this.createdAt = createdAt;
    }

    TopUpEntity(UUID id, UUID destinationWalletId, Kind kind, String merchantReference,
            String idempotencyKey, String cardReferenceFingerprint, BigDecimal amount, Status status,
            Instant createdAt) {
        this(id, destinationWalletId, null, kind, merchantReference, null, amount, status, createdAt);
        this.idempotencyKey = idempotencyKey;
        this.cardReferenceFingerprint = cardReferenceFingerprint;
    }

    UUID id() { return id; }

    UUID destinationWalletId() { return destinationWalletId; }

    UUID sourceAgentWalletId() { return sourceAgentWalletId; }

    Kind kind() { return kind; }

    String transferKey() { return transferKey; }

    String merchantReference() { return merchantReference; }

    String idempotencyKey() { return idempotencyKey; }

    String cardReferenceFingerprint() { return cardReferenceFingerprint; }

    String providerTransactionReference() { return providerTransactionReference; }

    void setProviderTransactionReference(String reference) { this.providerTransactionReference = reference; }

    BigDecimal amount() { return amount; }

    Status status() { return status; }

    void setStatus(Status status) { this.status = status; }

    enum Kind { CARD_TOP_UP, CASH_TOP_UP }

    enum Status { PENDING, CONFIRMED, DECLINED, UNKNOWN }
}
