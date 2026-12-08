package com.paylink.paylink.payments.domain;

import java.util.Optional;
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

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select payment from PaymentEntity payment where payment.id = :id")
    Optional<PaymentEntity> findForUpdate(@Param("id") UUID id);
}
