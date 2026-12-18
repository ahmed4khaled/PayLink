package com.paylink.paylink.notifications.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryState;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent.Outcome;

@Entity
@Table(name = "notification_deliveries")
public class NotificationEntity {
    @Id
    @Column(name = "notification_id", updatable = false)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "ready", updatable = false)
    private boolean ready = true;

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "payment_reference", nullable = false, length = 64, updatable = false)
    private String reference;

    @Column(name = "recipient_account_id", nullable = false, updatable = false)
    private UUID recipientAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 16, updatable = false)
    private Outcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 8, updatable = false)
    private NotificationChannel channel;

    @Column(name = "confirmed_total", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal confirmedTotal;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "message", nullable = false, length = 500, updatable = false)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_state", nullable = false, length = 16)
    private DeliveryState state;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "failure_class", length = 64)
    private String failureClass;

    @Column(name = "lease_token")
    private UUID leaseToken;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "correlation_id", nullable = false, updatable = false)
    private UUID correlationId;

    protected NotificationEntity() {
    }

    public NotificationEntity(UUID id, UUID eventId, UUID paymentId, String reference, UUID recipientAccountId,
            Outcome outcome, NotificationChannel channel, BigDecimal confirmedTotal, String currency, String message,
            UUID correlationId, Instant now) {
        this.id = id;
        this.eventId = eventId;
        this.paymentId = paymentId;
        this.reference = reference;
        this.recipientAccountId = recipientAccountId;
        this.outcome = outcome;
        this.channel = channel;
        this.confirmedTotal = confirmedTotal;
        this.currency = currency;
        this.message = message;
        this.correlationId = correlationId;
        this.state = DeliveryState.PENDING;
        this.attemptCount = 0;
        this.createdAt = now;
        this.nextAttemptAt = now;
    }

    public void claim(UUID token, Instant now, Instant until) {
        state = DeliveryState.PROCESSING;
        attemptCount++;
        leaseToken = token;
        leaseUntil = until;
        nextAttemptAt = until;
        failureClass = null;
    }

    public boolean owns(UUID token) {
        return state == DeliveryState.PROCESSING && token.equals(leaseToken);
    }

    public void failExhausted(Instant now) {
        if (state != DeliveryState.PENDING && state != DeliveryState.PROCESSING) {
            throw new IllegalStateException("Only an active notification can be exhausted");
        }
        state = DeliveryState.FAILED;
        failureClass = "RETRIES_EXHAUSTED";
        leaseToken = null;
        leaseUntil = null;
        nextAttemptAt = now;
    }

    public void finish(DeliveryState next, String safeFailureClass, Instant now, Instant retryAt) {
        state = next;
        failureClass = safeFailureClass;
        leaseToken = null;
        leaseUntil = null;
        if (next == DeliveryState.SENT) {
            sentAt = now;
            nextAttemptAt = now;
        } else if (next == DeliveryState.PENDING) {
            nextAttemptAt = retryAt;
        } else {
            nextAttemptAt = now;
        }
    }

    public UUID id() { return id; }
    public UUID paymentId() { return paymentId; }
    public String reference() { return reference; }
    public UUID recipientAccountId() { return recipientAccountId; }
    public NotificationChannel channel() { return channel; }
    public String message() { return message; }
    public DeliveryState state() { return state; }
    public int attemptCount() { return attemptCount; }
    public UUID leaseToken() { return leaseToken; }
    public Instant leaseUntil() { return leaseUntil; }
    public UUID correlationId() { return correlationId; }
    public String currency() { return currency; }
    public BigDecimal confirmedTotal() { return confirmedTotal; }
    public Outcome outcome() { return outcome; }
    public String messageContent() { return message; }
    public UUID eventId() { return eventId; }
    public java.time.Instant createdAt() { return createdAt; }
}
