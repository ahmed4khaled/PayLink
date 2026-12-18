package com.paylink.paylink.notifications.application;


import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Objects;

import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryResult;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.notifications.configuration.NotificationDeliveryRegistry;

@Service
@ConditionalOnProperty(
        prefix = "paylink.notifications",
        name = "persistence-enabled", havingValue = "true", matchIfMissing = true)
public class NotificationService {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(NotificationService.class);
    private final NotificationTransactions transactions;
    private final NotificationDeliveryRegistry deliveries;

    public NotificationService(NotificationTransactions transactions, NotificationDeliveryRegistry deliveries) {
        this.transactions = transactions;
        this.deliveries = deliveries;
    }

    public int recordOutcome(PaymentOutcomeEvent notice) {
        return transactions.record(notice);
    }

    public boolean dispatchOne() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Notification delivery must run outside database transactions");
        }
        var claim = transactions.claimNext();
        if (claim == null) {
            return false;
        }
        var delivery = deliveries.require(claim.channel());
        DeliveryResult result;
        try {
            result = Objects.requireNonNull(delivery.deliver(claim.command()),
                    "Notification adapter returned no delivery result");
        } catch (RuntimeException providerFailure) {
            result = new DeliveryResult(
                    com.paylink.paylink.notifications.api.DeliveryPort.Disposition.RETRYABLE_FAILURE,
                    "ADAPTER_FAILURE");
            LOGGER.warn("Notification delivery adapter failed notification={} channel={} attempt={}",
                    claim.notificationId(), claim.channel(), claim.attemptNumber());
        }
        var recorded = transactions.complete(claim, result);
        LOGGER.debug("Notification delivery notification={} reference={} channel={} result={} attempt={} recorded={}",
                claim.notificationId(), claim.paymentReference(), claim.channel(), result.disposition(),
                claim.attemptNumber(), recorded);
        return true;
    }

}
