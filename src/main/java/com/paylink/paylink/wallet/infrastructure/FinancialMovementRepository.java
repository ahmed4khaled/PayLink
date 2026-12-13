package com.paylink.paylink.wallet.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface FinancialMovementRepository extends JpaRepository<FinancialMovementEntity, UUID> {
    Optional<FinancialMovementEntity> findByOperationKey(String operationKey);

    Optional<FinancialMovementEntity> findByPaymentIdAndKind(UUID paymentId, FinancialMovementEntity.Kind kind);

    Optional<FinancialMovementEntity> findByTopUpIdAndKind(UUID topUpId, FinancialMovementEntity.Kind kind);

    Optional<FinancialMovementEntity> findByHoldMovementIdAndKind(
            UUID holdMovementId, FinancialMovementEntity.Kind kind);
}
