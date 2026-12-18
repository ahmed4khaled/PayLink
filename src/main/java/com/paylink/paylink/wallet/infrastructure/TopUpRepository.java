package com.paylink.paylink.wallet.infrastructure;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TopUpRepository extends JpaRepository<TopUpEntity, UUID> {
    Optional<TopUpEntity> findBySourceAgentWalletIdAndTransferKey(UUID sourceWalletId, String transferKey);

    Optional<TopUpEntity> findByMerchantReference(String merchantReference);

    Optional<TopUpEntity> findByDestinationWalletIdAndIdempotencyKey(UUID destinationWalletId,
            String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select topUp from TopUpEntity topUp where topUp.merchantReference = :reference")
    Optional<TopUpEntity> lockByMerchantReference(@Param("reference") String merchantReference);
}
