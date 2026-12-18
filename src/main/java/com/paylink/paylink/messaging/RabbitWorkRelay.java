package com.paylink.paylink.messaging;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.paylink.paylink.messaging.WorkTransactions.Work;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.MessageProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Only event identifiers cross the wire. Financial transactions never wait for a broker. */
@Component
@ConditionalOnProperty(name = "paylink.broker.enabled", havingValue = "true")
public class RabbitWorkRelay {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(RabbitWorkRelay.class);
    private final WorkTransactions work;
    private final ConnectionFactory factory = new ConnectionFactory();
    private final java.util.concurrent.ScheduledExecutorService relay =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("outbox-relay").factory());
    private Connection connection;
    private Channel publisher;
    private volatile boolean disconnected = true;

    public RabbitWorkRelay(WorkTransactions work, @Value("${paylink.broker.host}") String host,
            @Value("${paylink.broker.port:5672}") int port, @Value("${paylink.broker.username}") String username,
            @Value("${paylink.broker.password}") String password) {
        this.work = work;
        factory.setHost(host);
        factory.setPort(port);
        factory.setUsername(username);
        factory.setPassword(password);
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(3000);
        factory.setRequestedHeartbeat(10);
    }

    @PostConstruct
    void start() {
        relay.scheduleWithFixedDelay(this::tick, 0, 40, TimeUnit.MILLISECONDS);
    }

    private synchronized void tick() {
        if (relay.isShutdown()) {
            return;
        }
        try {
            if (disconnected || !connection.isOpen() || !publisher.isOpen()) {
                connect();
            }
            var lease = UUID.randomUUID();
            var items = work.claim(lease);
            if (!items.isEmpty()) {
                for (var item : items) {
                    publisher.basicPublish("", queue(item.topic()), true, MessageProperties.PERSISTENT_TEXT_PLAIN,
                            item.id().toString().getBytes(StandardCharsets.US_ASCII));
                }
                publisher.waitForConfirmsOrDie(5000);
                if (!disconnected) {
                    work.confirmed(lease);
                }
            }
        } catch (Exception failure) {
            disconnected = true;
            LOG.warn("Work relay unavailable, retrying from durable outbox ({})", failure.getClass().getSimpleName());
            try {
                Thread.sleep(2000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void connect() throws IOException, TimeoutException {
        if (connection != null) {
            connection.abort();
        }
        connection = factory.newConnection("paylink-work");
        disconnected = false;
        publisher = connection.createChannel();
        publisher.confirmSelect();
        publisher.addReturnListener(message -> disconnected = true);
        for (var topic : List.of("notifications", "reconciliation")) {
            var consumer = connection.createChannel();
            consumer.queueDeclare(queue(topic), true, false, false, null);
            consumer.basicQos(32);
            consumer.addShutdownListener(cause -> disconnected = true);
            consumer.basicConsume(queue(topic), false, (tag, delivery) -> {
                var sequence = delivery.getEnvelope().getDeliveryTag();
                try {
                    var id = UUID.fromString(new String(delivery.getBody(), StandardCharsets.US_ASCII));
                    work.receive(new Work(id, topic));
                } catch (RuntimeException failure) {
                    // The unconsumed outbox entry becomes eligible again after its lease. Avoid a hot nack loop.
                    LOG.warn("Deferred {} message ({})", topic, failure.getClass().getSimpleName());
                    consumer.basicReject(sequence, false);
                    return;
                }
                consumer.basicAck(sequence, false);
            }, tag -> disconnected = true);
        }
    }

    private static String queue(String topic) {
        return "paylink." + topic + ".v1";
    }

    @PreDestroy
    synchronized void stop() {
        relay.shutdownNow();
        if (connection != null) {
            connection.abort();
        }
    }
}
