package com.paylink.paylink.notifications.application;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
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
    private ScheduledExecutorService workers;
    @Value("${paylink.broker.enabled:false}")
    private boolean brokerEnabled;

    public NotificationDispatcher(NotificationService notifications) {
        this.notifications = notifications;
    }

    @PostConstruct
    void start() {
        if (brokerEnabled) {
            workers = Executors.newScheduledThreadPool(3,
                    Thread.ofPlatform().daemon().name("notification-dispatch-", 1).factory());
            for (int i = 0; i < 3; i++) {
                workers.scheduleWithFixedDelay(this::drain, 0, 50, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void drain() {
        try {
            for (int count = 0; count < 32 && !workers.isShutdown(); count++) {
                if (!notifications.dispatchOne()) {
                    break;
                }
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Notification delivery batch interrupted ({})", failure.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        if (workers != null) {
            workers.shutdownNow();
        }
    }

    @Scheduled(fixedDelayString = "${paylink.notifications.poll-interval:PT2S}")
    public void dispatchOne() {
        if (brokerEnabled) {
            return;
        }
        try {
            notifications.dispatchOne();
        } catch (RuntimeException failure) {
            LOGGER.error("Notification dispatcher iteration failed");
        }
    }
}
