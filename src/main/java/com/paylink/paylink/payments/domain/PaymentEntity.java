package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "payments")
class PaymentEntity {
    private static final PaymentStateMachine STATES = new PaymentStateMachine();

    @Id
    @Column(name = "payment_id", updatable = false)
    private UUID id;

    @Column(name = "public_reference", nullable = false, length = 64, updatable = false)
    private String publicReference;

    @Column(name = "payer_account_id", nullable = false, updatable = false)
    private UUID payerAccountId;

    @Column(name = "payer_wallet_id", nullable = false, updatable = false)
    private UUID payerWalletId;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private UUID quoteId;

    @Column(name = "biller_id", nullable = false, updatable = false)
    private UUID billerId;

    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "fingerprint_version")
    private Short fingerprintVersion;

    @Column(name = "request_fingerprint")
    private byte[] requestFingerprint;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private PaymentStatus status;

    @Column(name = "provider_correlation", length = 64)
    private String providerCorrelation;

    @Column(name = "dispatch_claimed_at")
    private Instant dispatchClaimedAt;

    @Column(name = "result_code", length = 64)
    private String resultCode;

    @Column(name = "receipt_reference", length = 128)
    private String receiptReference;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PaymentEntity() {
    }

    PaymentEntity(UUID id, String publicReference, UUID payerAccountId, UUID payerWalletId, UUID quoteId,
            UUID billerId, String idempotencyKey, Instant createdAt) {
        this.id = id;
        this.publicReference = publicReference;
        this.payerAccountId = payerAccountId;
        this.payerWalletId = payerWalletId;
        this.quoteId = quoteId;
        this.billerId = billerId;
        this.idempotencyKey = idempotencyKey;
        this.status = STATES.initialStatus();
        this.createdAt = createdAt;
    }

    UUID id() {
        return id;
    }

    String publicReference() {
        return publicReference;
    }

    UUID payerAccountId() {
        return payerAccountId;
    }

    UUID payerWalletId() {
        return payerWalletId;
    }

    UUID quoteId() {
        return quoteId;
    }

    UUID billerId() {
        return billerId;
    }

    String idempotencyKey() {
        return idempotencyKey;
    }

    Short fingerprintVersion() {
        return fingerprintVersion;
    }

    byte[] requestFingerprint() {
        return requestFingerprint == null ? null : requestFingerprint.clone();
    }

    void recordFingerprint(short version, byte[] fingerprint) {
        requestFingerprint = fingerprint.clone();
        fingerprintVersion = version;
    }

    PaymentStatus status() {
        return status;
    }

    String providerCorrelation() {
        return providerCorrelation;
    }

    Instant dispatchClaimedAt() {
        return dispatchClaimedAt;
    }

    void recordDispatch(String correlation, Instant claimedAt) {
        providerCorrelation = correlation;
        dispatchClaimedAt = claimedAt;
    }

    String resultCode() {
        return resultCode;
    }

    String receiptReference() {
        return receiptReference;
    }

    void transitionTo(PaymentStatus target, String resultCode, String receiptReference) {
        status = STATES.transition(status, target);
        this.resultCode = resultCode;
        this.receiptReference = receiptReference;
    }

    Instant createdAt() {
        return createdAt;
    }
}
