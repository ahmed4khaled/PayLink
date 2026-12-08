package com.paylink.paylink.payments.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

interface PaymentQuoteRepository extends Repository<PaymentQuoteEntity, UUID>, PaymentInserts<PaymentQuoteEntity> {
    Optional<PaymentQuoteEntity> findByIdAndPayerAccountId(UUID id, UUID payerAccountId);
}
