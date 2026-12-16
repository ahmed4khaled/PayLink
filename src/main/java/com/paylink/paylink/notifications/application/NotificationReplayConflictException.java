package com.paylink.paylink.notifications.application;

/** Indicates that a replay contradicts the first authoritative payment notification facts. */
public final class NotificationReplayConflictException extends IllegalStateException {
    public NotificationReplayConflictException(String message) {
        super(message);
    }
}
