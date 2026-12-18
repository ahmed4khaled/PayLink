package com.paylink.paylink.fraud.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Table(name = "payment_attempts")
@Immutable
class PaymentAttemptEntity {
    @Id
    @Column(name = "attempt_id", updatable = false)
    private UUID id;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "payer_account_id", nullable = false, updatable = false)
    private UUID payerAccountId;

    @Column(name = "attempted_at", nullable = false, updatable = false)
    private Instant attemptedAt;

    protected PaymentAttemptEntity() {
    }

    PaymentAttemptEntity(UUID id, UUID paymentId, UUID payerAccountId, Instant attemptedAt) {
        this.id = Objects.requireNonNull(id);
        this.paymentId = Objects.requireNonNull(paymentId);
        this.payerAccountId = Objects.requireNonNull(payerAccountId);
        this.attemptedAt = databaseTime(Objects.requireNonNull(attemptedAt));
    }

    static Instant databaseTime(Instant time) {
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    UUID id() {
        return id;
    }

    UUID paymentId() {
        return paymentId;
    }

    UUID payerAccountId() {
        return payerAccountId;
    }

    Instant attemptedAt() {
        return attemptedAt;
    }
}
