package com.paylink.paylink.notifications.infrastructure;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.paylink.paylink.notifications.api.DeliveryPort;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;

/** Deterministic local adapter, clearly marked as simulation and isolated from business rules. */
public class SimulatedDeliveryAdapter implements DeliveryPort {
    private final NotificationChannel channel;
    private final NotificationsProperties properties;

    public SimulatedDeliveryAdapter(NotificationChannel channel, NotificationsProperties properties) {
        this.channel = channel;
        this.properties = properties;
    }

    @Override
    public NotificationChannel channel() {
        return channel;
    }

    @Override
    public DeliveryResult deliver(DeliveryCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Notification provider must run outside a transaction");
        }
        return switch (properties.getSimulatedDisposition()) {
            case DELIVERED -> new DeliveryResult(Disposition.DELIVERED, null);
            case RETRYABLE_FAILURE -> new DeliveryResult(Disposition.RETRYABLE_FAILURE, "SIMULATED_TEMPORARY");
            case PERMANENT_FAILURE -> new DeliveryResult(Disposition.PERMANENT_FAILURE, "SIMULATED_PERMANENT");
            case UNCERTAIN -> new DeliveryResult(Disposition.UNCERTAIN, "SIMULATED_UNCERTAIN");
        };
    }
}
