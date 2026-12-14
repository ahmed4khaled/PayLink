package com.paylink.paylink.notifications.infrastructure;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "notification_delivery_attempts")
public class DeliveryAttemptEntity {
    @Id
    @Column(name = "attempt_id", updatable = false)
    private UUID id;

    @Column(name = "notification_id", nullable = false, updatable = false)
    private UUID notificationId;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "result", length = 24)
    private Result result;

    @Column(name = "failure_class", length = 64)
    private String failureClass;

    protected DeliveryAttemptEntity() {
    }

    public DeliveryAttemptEntity(UUID id, UUID notificationId, int attemptNumber, Instant startedAt) {
        this.id = id;
        this.notificationId = notificationId;
        this.attemptNumber = attemptNumber;
        this.startedAt = startedAt;
    }

    public void complete(Result result, String safeFailureClass, Instant now) {
        if (completedAt != null || this.result != null) {
            throw new IllegalStateException("Delivery attempt is already complete");
        }
        this.result = result;
        this.failureClass = safeFailureClass;
        this.completedAt = now;
    }

    public int attemptNumber() { return attemptNumber; }

    public enum Result { DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE, UNCERTAIN }
}
