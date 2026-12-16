package com.paylink.paylink.notifications.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;

@Configuration
public class EmailSimulationConfiguration {
    @Bean
    SimulatedDeliveryAdapter emailDelivery(NotificationsProperties properties) {
        return new SimulatedDeliveryAdapter(NotificationChannel.EMAIL, properties);
    }
}
