package com.paylink.paylink.notifications.api;

import java.util.Objects;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractValues;

/** Provider boundary. Real adapters may resolve recipient routing in Accounts-owned infrastructure. */
public interface DeliveryPort {
    NotificationChannel channel();

    DeliveryResult deliver(DeliveryCommand command);

    record DeliveryCommand(AccountId recipientAccountId, String message, String idempotencyKey) {
        public DeliveryCommand {
            Objects.requireNonNull(recipientAccountId);
            Objects.requireNonNull(message);
            if (message.isBlank() || message.length() > 500
                    || message.codePoints().anyMatch(code -> Character.isISOControl(code) && code != '\n')) {
                throw new IllegalArgumentException("Invalid notification message");
            }
            ContractValues.token(idempotencyKey, 128);
        }
    }

    record DeliveryResult(Disposition disposition, String safeFailureClass) {
        public DeliveryResult {
            if (disposition == null) {
                throw new IllegalArgumentException("Disposition is required");
            }
            if (safeFailureClass != null
                    && !safeFailureClass.matches("[A-Z][A-Z0-9_]{0,63}")) {
                throw new IllegalArgumentException("Failure class must be a safe code");
            }
            if (disposition == Disposition.DELIVERED && safeFailureClass != null) {
                throw new IllegalArgumentException("Delivered result cannot include a failure class");
            }
            if (disposition != Disposition.DELIVERED && safeFailureClass == null) {
                throw new IllegalArgumentException("Failed result requires a safe failure class");
            }
        }
    }

    enum Disposition { DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE, UNCERTAIN }
}
