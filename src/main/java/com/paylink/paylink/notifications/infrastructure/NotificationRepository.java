package com.paylink.paylink.notifications.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.paylink.paylink.notifications.domain.NotificationLifecycle.DeliveryState;

public interface NotificationRepository extends Repository<NotificationEntity, UUID> {
    public <S extends NotificationEntity> S save(S entity);

    public List<NotificationEntity> findByPaymentIdOrderByCreatedAt(UUID paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select n from NotificationEntity n where n.ready = true and ("
            + "(n.state = :pending and n.nextAttemptAt <= :now) or "
            + "(n.state = :processing and n.leaseUntil <= :now)) order by n.createdAt, n.id")
    public List<NotificationEntity> findEligible(@Param("pending") DeliveryState pending,
            @Param("processing") DeliveryState processing, @Param("now") Instant now, Pageable pageable);

    public java.util.Optional<NotificationEntity> findById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NotificationEntity n where n.id = :id")
    public java.util.Optional<NotificationEntity> findByIdForUpdate(@Param("id") UUID id);
}
