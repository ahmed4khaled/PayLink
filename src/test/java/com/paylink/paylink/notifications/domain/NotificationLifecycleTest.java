package com.paylink.paylink.notifications.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryResultKind;
import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryState;

class NotificationLifecycleTest {
    private final NotificationLifecycle lifecycle = new NotificationLifecycle();

    @Test
    void deliveredFirstAttemptBecomesSent() {
        assertThat(lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.DELIVERED, 1, 4))
                .isEqualTo(DeliveryState.SENT);
    }

    @Test
    void retryableAndUncertainFailuresRemainPendingUntilBoundedLimit() {
        assertThat(lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.RETRYABLE_FAILURE, 1, 4))
                .isEqualTo(DeliveryState.PENDING);
        assertThat(lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.UNCERTAIN, 3, 4))
                .isEqualTo(DeliveryState.PENDING);
        assertThat(lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.RETRYABLE_FAILURE, 4, 4))
                .isEqualTo(DeliveryState.FAILED);
    }

    @Test
    void permanentFailureIsTerminalWithoutRetry() {
        assertThat(lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.PERMANENT_FAILURE, 1, 4))
                .isEqualTo(DeliveryState.FAILED);
    }

    @Test
    void sentAndFailedNotificationsCannotTransitionAgain() {
        assertThatIllegalStateException().isThrownBy(() ->
                lifecycle.after(DeliveryState.SENT, DeliveryResultKind.RETRYABLE_FAILURE, 1, 4));
        assertThatIllegalStateException().isThrownBy(() ->
                lifecycle.after(DeliveryState.FAILED, DeliveryResultKind.DELIVERED, 1, 4));
    }

    @Test
    void processingStateAndAttemptBoundsAreValidated() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                lifecycle.after(DeliveryState.PENDING, DeliveryResultKind.DELIVERED, 1, 4));
        assertThatIllegalArgumentException().isThrownBy(() ->
                lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.DELIVERED, 0, 4));
        assertThatIllegalArgumentException().isThrownBy(() ->
                lifecycle.after(DeliveryState.PROCESSING, DeliveryResultKind.DELIVERED, 5, 4));
    }
}
