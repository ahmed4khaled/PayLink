package com.paylink.paylink.fraud.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PaymentAttemptRepository extends Repository<PaymentAttemptEntity, UUID>,
        PaymentAttemptInserts<PaymentAttemptEntity> {
    Optional<PaymentAttemptEntity> findById(UUID id);

    default long countQualifyingAttempts(UUID payerAccountId, Instant currentAttemptTime) {
        Objects.requireNonNull(payerAccountId);
        var upperBoundary = PaymentAttemptEntity.databaseTime(Objects.requireNonNull(currentAttemptTime));
        return countInWindow(payerAccountId, upperBoundary.minusSeconds(60), upperBoundary);
    }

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
