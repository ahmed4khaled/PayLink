package com.paylink.paylink.notifications.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import com.paylink.paylink.notifications.api.DeliveryPort;
import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryCommand;
import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryResult;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import java.util.UUID;

class NotificationDeliveryRegistryTest {
    @Test
    void rejectsDuplicateChannelRegistrationAndUnsupportedChannel() {
        var sms = new Stub(NotificationChannel.SMS);
        var properties = new NotificationsProperties();
        assertThatIllegalStateException().isThrownBy(() ->
                new NotificationDeliveryRegistry(List.of(sms, new Stub(NotificationChannel.SMS)), properties));
        var registry = new NotificationDeliveryRegistry(List.of(sms, new Stub(NotificationChannel.PUSH)), properties);
        assertThat(registry.require(NotificationChannel.SMS)).isSameAs(sms);
        assertThatThrownBy(() -> registry.require(NotificationChannel.EMAIL))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void emailIsNotEnabledByDefaultAndAllChannelFlagsAreConfigurable() {
        var properties = new NotificationsProperties();

        assertThat(properties.getEnabledChannels()).containsExactlyInAnyOrder(
                NotificationChannel.SMS, NotificationChannel.PUSH);
        properties.setEnabledChannels(Set.of(NotificationChannel.SMS, NotificationChannel.EMAIL));
        assertThat(properties.getEnabledChannels())
                .containsExactlyInAnyOrder(NotificationChannel.SMS, NotificationChannel.EMAIL);
    }

    @Test
    void rejectsInvalidRetryAndLeaseConfiguration() {
        var properties = new NotificationsProperties();
        assertThat(properties.isTimingConfigurationValid()).isTrue();
        properties.setRetryDelay(Duration.ofSeconds(-1));
        assertThat(properties.isTimingConfigurationValid()).isFalse();
        properties.setRetryDelay(Duration.ZERO);
        properties.setProcessingLease(Duration.ZERO);
        assertThat(properties.isTimingConfigurationValid()).isFalse();
    }

    @Test
    void actualConfigurationBindingRejectsNonpositiveLeaseAtStartup() {
        new ApplicationContextRunner().withUserConfiguration(PropertiesConfiguration.class)
                .withPropertyValues("paylink.notifications.processing-lease=PT0S")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void deliveryCommandRejectsMissingOrMalformedInputs() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new DeliveryCommand(new AccountId(UUID.randomUUID()), "", "notification:SMS"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new DeliveryCommand(new AccountId(UUID.randomUUID()), "message", "invalid key with spaces"));
    }

    private record Stub(NotificationChannel channel) implements DeliveryPort {
        @Override
        public DeliveryResult deliver(DeliveryCommand command) {
            return new DeliveryResult(Disposition.DELIVERED, null);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(NotificationsProperties.class)
    static class PropertiesConfiguration {
    }
}
