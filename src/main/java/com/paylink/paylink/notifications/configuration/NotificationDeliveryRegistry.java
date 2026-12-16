package com.paylink.paylink.notifications.configuration;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.paylink.paylink.notifications.api.DeliveryPort;
import com.paylink.paylink.notifications.api.NotificationChannel;

@Component
public class NotificationDeliveryRegistry {
    private final Map<NotificationChannel, DeliveryPort> ports = new EnumMap<>(NotificationChannel.class);

    public NotificationDeliveryRegistry(List<DeliveryPort> deliveries, NotificationsProperties properties) {
        for (var delivery : deliveries) {
            if (ports.putIfAbsent(delivery.channel(), delivery) != null) {
                throw new IllegalStateException("Duplicate notification delivery channel: " + delivery.channel());
            }
        }
        Set<NotificationChannel> enabled = properties.getEnabledChannels();
        for (var channel : enabled) {
            if (!ports.containsKey(channel)) {
                throw new IllegalStateException("No delivery adapter configured for enabled channel: " + channel);
            }
        }
    }

    public DeliveryPort require(NotificationChannel channel) {
        var port = ports.get(channel);
        if (port == null) {
            throw new UnsupportedOperationException("Unsupported notification channel: " + channel);
        }
        return port;
    }
}
