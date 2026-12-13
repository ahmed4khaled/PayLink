package com.paylink.paylink.wallet.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface TopUpRepository extends JpaRepository<TopUpEntity, UUID> {
    Optional<TopUpEntity> findBySourceAgentWalletIdAndTransferKey(UUID sourceWalletId, String transferKey);

    Optional<TopUpEntity> findByMerchantReference(String merchantReference);
}
