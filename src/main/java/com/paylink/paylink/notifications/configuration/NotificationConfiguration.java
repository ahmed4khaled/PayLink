package com.paylink.paylink.notifications.configuration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.paylink.paylink.notifications.domain.NotificationMessageFactory;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(NotificationsProperties.class)
public class NotificationConfiguration {
    @Bean
    NotificationMessageFactory notificationMessageFactory() {
        return new NotificationMessageFactory();
    }
}
