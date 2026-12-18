package com.paylink.paylink.fees.infrastructure.jpa;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FeeRuleRepository extends JpaRepository<FeeRuleEntity, UUID> {
    Optional<FeeRuleEntity> findFirstByServiceIdAndActiveTrue(UUID serviceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rule from FeeRuleEntity rule where rule.serviceId = :serviceId and rule.active = true")
    Optional<FeeRuleEntity> findActiveForUpdate(@Param("serviceId") UUID serviceId);

}
