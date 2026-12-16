package com.paylink.paylink.notifications.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface DeliveryAttemptRepository extends Repository<DeliveryAttemptEntity, UUID> {
    public <S extends DeliveryAttemptEntity> S save(S entity);

    public Optional<DeliveryAttemptEntity> findFirstByNotificationIdAndCompletedAtIsNullOrderByAttemptNumberDesc(
            UUID notificationId);

    public Optional<DeliveryAttemptEntity> findByNotificationIdAndAttemptNumberAndCompletedAtIsNull(
            UUID notificationId, int attemptNumber);
}
