package com.paylink.paylink.payments.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

interface PaymentStatusHistoryRepository extends Repository<PaymentStatusHistoryEntity, PaymentStatusHistoryEntity.Id>,
        PaymentInserts<PaymentStatusHistoryEntity> {
    List<PaymentStatusHistoryEntity> findByIdPaymentIdOrderByIdSequenceNoAsc(UUID paymentId);
}
