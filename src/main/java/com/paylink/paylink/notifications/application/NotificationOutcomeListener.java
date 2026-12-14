package com.paylink.paylink.notifications.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.paylink.paylink.payments.api.PaymentOutcomeEvent;

@Component
@ConditionalOnProperty(
        prefix = "paylink.notifications",
        name = "persistence-enabled", havingValue = "true", matchIfMissing = true)
public class NotificationOutcomeListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationOutcomeListener.class);
    private final NotificationService notifications;

    public NotificationOutcomeListener(NotificationService notifications) {
        this.notifications = notifications;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCommittedOutcome(PaymentOutcomeEvent notice) {
        try {
            notifications.recordOutcome(notice);
        } catch (RuntimeException failure) {
            LOGGER.error("Committed payment notification could not be recorded payment={} outcome={} failureClass={}",
                    notice.paymentId().value(), notice.outcome(), failure.getClass().getSimpleName());
        }
    }
}
