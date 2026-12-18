package com.paylink.paylink.notifications.application;

import java.time.Clock;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryCommand;
import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryResult;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;
import com.paylink.paylink.notifications.domain.NotificationLifecycle;
import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryResultKind;
import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryState;
import com.paylink.paylink.notifications.domain.NotificationMessageFactory;
import com.paylink.paylink.notifications.infrastructure.DeliveryAttemptEntity;
import com.paylink.paylink.notifications.infrastructure.DeliveryAttemptRepository;
import com.paylink.paylink.notifications.infrastructure.NotificationRepository;

@Service
@ConditionalOnProperty(
        prefix = "paylink.notifications",
        name = "persistence-enabled", havingValue = "true", matchIfMissing = true)
public class NotificationTransactions {
    private final NotificationRepository notifications;
    private final DeliveryAttemptRepository attempts;
    private final JdbcTemplate jdbc;
    private final NotificationMessageFactory messages;
    private final NotificationsProperties properties;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${paylink.broker.enabled:false}")
    private boolean brokerEnabled;

    private final NotificationLifecycle lifecycle = new NotificationLifecycle();

    public NotificationTransactions(NotificationRepository notifications, DeliveryAttemptRepository attempts,
            JdbcTemplate jdbc,
            NotificationMessageFactory messages, NotificationsProperties properties, Clock clock) {
        this.notifications = notifications;
        this.attempts = attempts;
        this.jdbc = jdbc;
        this.messages = messages;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public int record(PaymentOutcomeEvent notice) {
        var message = messages.create(notice);
        var now = clock.instant();
        var outcomeInserted = jdbc.update("""
                INSERT INTO payment_notification_outcomes (
                    payment_id, event_id, payment_reference, recipient_account_id, outcome,
                    confirmed_total, currency, message, occurred_at, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (payment_id) DO NOTHING
                """, notice.paymentId().value(), notice.eventId(), notice.reference().value(),
                notice.recipientAccountId().value(), notice.outcome().name(), notice.confirmedTotal().amount(),
                notice.confirmedTotal().currency().getCurrencyCode(), message,
                java.sql.Timestamp.from(notice.occurredAt()),
                notice.correlationId().value());
        if (outcomeInserted == 0) {
            validateOutcomeReplay(notice, message);
        }
        var count = 0;
        for (var channel : properties.getEnabledChannels()) {
            var inserted = jdbc.update("""
                    INSERT INTO notification_deliveries (
                        notification_id, event_id, payment_id, payment_reference, recipient_account_id,
                        outcome, channel, confirmed_total, currency, message, delivery_state, attempt_count,
                        created_at, next_attempt_at, correlation_id, ready)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?, ?, ?)
                    ON CONFLICT ON CONSTRAINT notification_outcome_channel_uq DO NOTHING
                    """, UUID.randomUUID(), notice.eventId(), notice.paymentId().value(), notice.reference().value(),
                    notice.recipientAccountId().value(), notice.outcome().name(), channel.name(),
                    notice.confirmedTotal().amount(), notice.confirmedTotal().currency().getCurrencyCode(), message,
                    java.sql.Timestamp.from(now), java.sql.Timestamp.from(now),
                    notice.correlationId().value(), !brokerEnabled);
            if (inserted == 1) {
                count++;
            } else {
                validateChannelReplay(notice, channel, message);
            }
        }
        if (brokerEnabled && outcomeInserted == 1) {
            jdbc.update("INSERT INTO work_outbox(event_id, topic) VALUES (?, 'notifications')", notice.eventId());
        }
        return count;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void authorizeDispatch(UUID eventId) {
        if (jdbc.update("UPDATE notification_deliveries SET ready=true WHERE event_id=? AND NOT ready",
                eventId) == 0) {
            throw new IllegalStateException("Missing notification intents");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Claim claimNext() {
        var now = clock.instant();
        var maximumAttempts = properties.getMaxRetries() + 1;
        var eligible = notifications.findEligible(DeliveryState.PENDING, DeliveryState.PROCESSING, now,
                PageRequest.of(0, brokerEnabled ? 1 : 100));
        for (var notification : eligible) {
            if (notification.state() == DeliveryState.PROCESSING) {
                var expiredAttempt = attempts.findByNotificationIdAndAttemptNumberAndCompletedAtIsNull(
                        notification.id(), notification.attemptCount()).orElseThrow(() ->
                                new IllegalStateException("Expired notification has no matching open attempt"));
                expiredAttempt.complete(DeliveryAttemptEntity.Result.UNCERTAIN, "LEASE_EXPIRED", now);
                attempts.save(expiredAttempt);
            }
            if (notification.attemptCount() >= maximumAttempts) {
                notification.failExhausted(now);
                notifications.save(notification);
                continue;
            }
            var token = UUID.randomUUID();
            var nextAttempt = notification.attemptCount() + 1;
            notification.claim(token, now, now.plus(properties.getProcessingLease()));
            notifications.save(notification);
            attempts.save(new DeliveryAttemptEntity(UUID.randomUUID(), notification.id(), nextAttempt, now));
            return new Claim(notification.id(), token,
                    new DeliveryCommand(new com.paylink.paylink.shared.AccountIdentity.AccountId(
                            notification.recipientAccountId()),
                            notification.message(), notification.id().toString() + ":" + notification.channel()),
                    notification.channel(), nextAttempt, maximumAttempts, notification.reference());
        }
        return null;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean complete(Claim claim, DeliveryResult result) {
        var notification = notifications.findByIdForUpdate(claim.notificationId()).orElseThrow(() ->
                new IllegalStateException("Claimed notification no longer exists"));
        if (!notification.owns(claim.leaseToken())) {
            return false;
        }
        if (notification.attemptCount() != claim.attemptNumber()) {
            throw new IllegalStateException("Claim attempt number does not match notification state");
        }
        var attempt = attempts.findByNotificationIdAndAttemptNumberAndCompletedAtIsNull(
                claim.notificationId(), claim.attemptNumber()).orElseThrow(() ->
                        new IllegalStateException("Claim has no matching open attempt"));
        var now = clock.instant();
        var kind = switch (result.disposition()) {
            case DELIVERED -> DeliveryResultKind.DELIVERED;
            case RETRYABLE_FAILURE -> DeliveryResultKind.RETRYABLE_FAILURE;
            case PERMANENT_FAILURE -> DeliveryResultKind.PERMANENT_FAILURE;
            case UNCERTAIN -> DeliveryResultKind.UNCERTAIN;
        };
        var nextState = lifecycle.after(notification.state(), kind, claim.attemptNumber(), claim.maximumAttempts());
        var retryAt = now.plus(properties.getRetryDelay());
        notification.finish(nextState, result.safeFailureClass(), now, retryAt);
        notifications.save(notification);
        attempt.complete(map(result.disposition()), result.safeFailureClass(), now);
        attempts.save(attempt);
        return true;
    }

    private void validateOutcomeReplay(PaymentOutcomeEvent notice, String message) {
        var existing = jdbc.queryForMap("""
                SELECT outcome, payment_reference, recipient_account_id, confirmed_total, currency, message
                FROM payment_notification_outcomes WHERE payment_id = ?
                """, notice.paymentId().value());
        var existingOutcome = (String) existing.get("outcome");
        if (!existingOutcome.equals(notice.outcome().name())) {
            throw new NotificationReplayConflictException("Contradictory final payment outcomes for one payment");
        }
        validateImmutableMaterial(existing, notice, message);
    }

    private void validateChannelReplay(PaymentOutcomeEvent notice, NotificationChannel channel, String message) {
        var existing = jdbc.queryForMap("""
                SELECT outcome, payment_reference, recipient_account_id, confirmed_total, currency, message
                FROM notification_deliveries WHERE payment_id = ? AND channel = ?
                """, notice.paymentId().value(), channel.name());
        if (!existing.get("outcome").equals(notice.outcome().name())) {
            throw new NotificationReplayConflictException("Contradictory final payment outcomes for one payment");
        }
        validateImmutableMaterial(existing, notice, message);
    }

    private static void validateImmutableMaterial(java.util.Map<String, Object> existing,
            PaymentOutcomeEvent notice, String message) {
        var sameImmutableMaterial = existing.get("payment_reference").equals(notice.reference().value())
                && existing.get("recipient_account_id").equals(notice.recipientAccountId().value())
                && ((java.math.BigDecimal) existing.get("confirmed_total"))
                        .compareTo(notice.confirmedTotal().amount()) == 0
                && existing.get("currency").toString().trim()
                        .equals(notice.confirmedTotal().currency().getCurrencyCode())
                && existing.get("message").equals(message);
        if (!sameImmutableMaterial) {
            throw new NotificationReplayConflictException(
                    "Conflicting immutable notification material for an existing payment outcome");
        }
    }

    private static DeliveryAttemptEntity.Result map(
            com.paylink.paylink.notifications.api.DeliveryPort.Disposition result) {
        return switch (result) {
            case DELIVERED -> DeliveryAttemptEntity.Result.DELIVERED;
            case RETRYABLE_FAILURE -> DeliveryAttemptEntity.Result.RETRYABLE_FAILURE;
            case PERMANENT_FAILURE -> DeliveryAttemptEntity.Result.PERMANENT_FAILURE;
            case UNCERTAIN -> DeliveryAttemptEntity.Result.UNCERTAIN;
        };
    }

    public record Claim(UUID notificationId, UUID leaseToken, DeliveryCommand command,
            NotificationChannel channel, int attemptNumber, int maximumAttempts, String paymentReference) {
        public Claim {
            java.util.Objects.requireNonNull(notificationId);
            java.util.Objects.requireNonNull(leaseToken);
            java.util.Objects.requireNonNull(command);
            java.util.Objects.requireNonNull(channel);
            if (attemptNumber < 1 || maximumAttempts < 1 || attemptNumber > maximumAttempts) {
                throw new IllegalArgumentException("Invalid notification claim budget");
            }
            java.util.Objects.requireNonNull(paymentReference);
        }
    }
}
