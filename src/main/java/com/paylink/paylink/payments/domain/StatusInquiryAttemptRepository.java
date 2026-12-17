package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface StatusInquiryAttemptRepository extends Repository<StatusInquiryAttemptEntity, StatusInquiryAttemptEntity.Id>,
        PaymentInserts<StatusInquiryAttemptEntity> {
    @Query("""
            select attempt.id from StatusInquiryAttemptEntity attempt
            where attempt.dueAt <= :now and attempt.finishedAt is null
              and (attempt.leaseUntil is null or attempt.leaseUntil <= :now)
              and exists (select payment.id from PaymentEntity payment
                  where payment.id = attempt.id.paymentId and payment.status in :paymentStatuses)
              and not exists (select earlier.id from StatusInquiryAttemptEntity earlier
                  where earlier.id.paymentId = attempt.id.paymentId
                    and earlier.id.attemptNo < attempt.id.attemptNo and earlier.finishedAt is null)
            order by attempt.dueAt, attempt.id.paymentId, attempt.id.attemptNo
            """)
    List<StatusInquiryAttemptEntity.Id> findDueIds(@Param("paymentStatuses") Set<PaymentStatus> paymentStatuses,
            @Param("now") Instant now, Pageable pageable);

    boolean existsById(StatusInquiryAttemptEntity.Id id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select attempt from StatusInquiryAttemptEntity attempt where attempt.id = :id")
    Optional<StatusInquiryAttemptEntity> findForUpdate(@Param("id") StatusInquiryAttemptEntity.Id id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select attempt from StatusInquiryAttemptEntity attempt where attempt.id.paymentId = :paymentId "
            + "order by attempt.id.attemptNo")
    List<StatusInquiryAttemptEntity> findAllForPaymentForUpdate(@Param("paymentId") java.util.UUID paymentId);
}
