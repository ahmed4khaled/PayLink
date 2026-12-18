package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Table(name = "payment_status_history")
@Immutable
class PaymentStatusHistoryEntity {
    @EmbeddedId
    private Id id;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 16)
    private PaymentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 16)
    private PaymentStatus toStatus;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "evidence_ref", length = 128)
    private String evidenceRef;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected PaymentStatusHistoryEntity() {
    }

    PaymentStatusHistoryEntity(UUID paymentId, int sequenceNo, PaymentStatus fromStatus, PaymentStatus toStatus,
            String reasonCode, String evidenceRef, Instant occurredAt) {
        this.id = new Id(paymentId, sequenceNo);
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reasonCode = reasonCode;
        this.evidenceRef = evidenceRef;
        this.occurredAt = occurredAt;
    }

    Id id() {
        return id;
    }

    PaymentStatus fromStatus() {
        return fromStatus;
    }

    PaymentStatus toStatus() {
        return toStatus;
    }

    String reasonCode() {
        return reasonCode;
    }

    String evidenceRef() {
        return evidenceRef;
    }

    Instant occurredAt() {
        return occurredAt;
    }

    @Embeddable
    record Id(@Column(name = "payment_id") UUID paymentId, @Column(name = "sequence_no") int sequenceNo) {
    }
}
