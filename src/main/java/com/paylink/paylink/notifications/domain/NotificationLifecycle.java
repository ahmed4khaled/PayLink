package com.paylink.paylink.notifications.domain;

import java.time.Instant;
import java.util.Objects;

public final class NotificationLifecycle {
    public DeliveryState after(DeliveryState current, DeliveryResultKind result, int attempts,
            int maxAttempts) {
        Objects.requireNonNull(current);
        Objects.requireNonNull(result);
        if (current == DeliveryState.SENT || current == DeliveryState.FAILED) {
            throw new IllegalStateException("Terminal notification cannot transition");
        }
        if (current != DeliveryState.PROCESSING || attempts < 1 || maxAttempts < 1 || attempts > maxAttempts) {
            throw new IllegalArgumentException("Invalid processing attempt");
        }
        return switch (result) {
            case DELIVERED -> DeliveryState.SENT;
            case PERMANENT_FAILURE -> DeliveryState.FAILED;
            case RETRYABLE_FAILURE, UNCERTAIN -> attempts < maxAttempts
                    ? DeliveryState.PENDING : DeliveryState.FAILED;
        };
    }

    public enum DeliveryState { PENDING, PROCESSING, SENT, FAILED }

    public enum DeliveryResultKind { DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE, UNCERTAIN }

    public record RetrySchedule(Instant nextAttemptAt) {
        public RetrySchedule {
            Objects.requireNonNull(nextAttemptAt);
        }
    }
}
