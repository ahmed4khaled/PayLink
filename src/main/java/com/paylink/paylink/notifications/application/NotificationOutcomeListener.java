package com.paylink.paylink.notifications.application;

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
    private final NotificationService notifications;

    public NotificationOutcomeListener(NotificationService notifications) {
        this.notifications = notifications;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPendingCommitOutcome(PaymentOutcomeEvent notice) {
        notifications.recordOutcome(notice);
    }
}
