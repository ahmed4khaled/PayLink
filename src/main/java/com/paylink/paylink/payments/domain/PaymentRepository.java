package com.paylink.paylink.payments.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

interface PaymentRepository extends Repository<PaymentEntity, UUID>, PaymentInserts<PaymentEntity> {
    Optional<PaymentEntity> findById(UUID id);

    Optional<PaymentEntity> findByPublicReference(String publicReference);

    Optional<PaymentEntity> findByPayerAccountIdAndIdempotencyKey(UUID payerAccountId, String idempotencyKey);

    @Query("""
            select sum(quote.total) from PaymentEntity payment
            join PaymentQuoteEntity quote on quote.id = payment.quoteId
            where payment.payerAccountId = :payerAccountId
              and payment.createdAt >= :start and payment.createdAt < :end
              and payment.status in :statuses
            """)
    Optional<BigDecimal> sumAcceptedTotals(@Param("payerAccountId") UUID payerAccountId,
            @Param("start") Instant start, @Param("end") Instant end,
            @Param("statuses") Set<PaymentStatus> statuses);

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select payment from PaymentEntity payment where payment.id = :id")
    Optional<PaymentEntity> findForUpdate(@Param("id") UUID id);
}
