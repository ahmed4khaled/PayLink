package com.paylink.paylink.notifications.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.paylink.paylink.notifications.api.DeliveryPort;
import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryCommand;
import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryResult;
import com.paylink.paylink.notifications.api.DeliveryPort.Disposition;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.notifications.configuration.NotificationDeliveryRegistry;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;
import com.paylink.paylink.shared.AccountIdentity.AccountId;

class NotificationServiceTest {
    @Test
    void nullAdapterResultIsRecordedAsRetryableFailureWithoutLeavingClaimUncompleted() {
        var transactions = mock(NotificationTransactions.class);
        var properties = new NotificationsProperties();
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        var adapter = new NullResultAdapter();
        var registry = new NotificationDeliveryRegistry(List.of(adapter), properties);
        var command = new DeliveryCommand(new AccountId(UUID.randomUUID()), "Safe message", "notification:SMS");
        var claim = new NotificationTransactions.Claim(UUID.randomUUID(), UUID.randomUUID(), command,
                NotificationChannel.SMS, 1, 4, "PAY-123");
        when(transactions.claimNext()).thenReturn(claim);
        when(transactions.complete(any(), any())).thenReturn(true);
        var service = new NotificationService(transactions, registry);

        assertThat(service.dispatchOne()).isTrue();

        var result = org.mockito.ArgumentCaptor.forClass(DeliveryResult.class);
        verify(transactions).complete(org.mockito.ArgumentMatchers.eq(claim), result.capture());
        assertThat(result.getValue().disposition()).isEqualTo(Disposition.RETRYABLE_FAILURE);
        assertThat(result.getValue().safeFailureClass()).isEqualTo("ADAPTER_FAILURE");
    }

    @Test
    void enabledChannelWithoutAdapterFailsDuringRegistryConstruction() {
        var properties = new NotificationsProperties();
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.EMAIL));

        assertThatThrownBy(() -> new NotificationDeliveryRegistry(List.of(), properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No delivery adapter configured");
    }

    private static final class NullResultAdapter implements DeliveryPort {
        @Override public NotificationChannel channel() { return NotificationChannel.SMS; }
        @Override public DeliveryResult deliver(DeliveryCommand command) { return null; }
    }
}
