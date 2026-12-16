package com.paylink.paylink.notifications.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression(
        "${spring.data.jpa.repositories.enabled:true} and ${paylink.notifications.dispatch-enabled:true}")
public class NotificationDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationDispatcher.class);
    private final NotificationService notifications;

    public NotificationDispatcher(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Scheduled(fixedDelayString = "${paylink.notifications.poll-interval:PT2S}")
    public void dispatchOne() {
        try {
            notifications.dispatchOne();
        } catch (RuntimeException failure) {
            LOGGER.error("Notification dispatcher iteration failed");
        }
    }
}
