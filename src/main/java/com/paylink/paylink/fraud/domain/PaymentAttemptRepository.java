package com.paylink.paylink.fraud.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PaymentAttemptRepository extends Repository<PaymentAttemptEntity, UUID>,
        PaymentAttemptInserts<PaymentAttemptEntity> {
    Optional<PaymentAttemptEntity> findById(UUID id);

    /** Counts one payer's attempts in (windowStart, currentAttemptTime] using caller-supplied microsecond bounds. */
    @Query("""
            select count(attempt) from PaymentAttemptEntity attempt
            where attempt.payerAccountId = :payerAccountId
              and attempt.attemptedAt > :windowStart
              and attempt.attemptedAt <= :currentAttemptTime
            """)
    long countInWindow(@Param("payerAccountId") UUID payerAccountId,
            @Param("windowStart") Instant windowStart,
            @Param("currentAttemptTime") Instant currentAttemptTime);
}
