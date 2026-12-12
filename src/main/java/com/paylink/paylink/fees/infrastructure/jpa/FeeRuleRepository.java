package com.paylink.paylink.fees.infrastructure.jpa;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface FeeRuleRepository extends Repository<FeeRuleEntity, UUID> {
    Optional<FeeRuleEntity> findFirstByServiceIdAndActiveTrue(UUID serviceId);
}
