package com.paylink.paylink.fees.infrastructure.jpa;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface FeeTierRepository extends Repository<FeeTierEntity, UUID> {
    List<FeeTierEntity> findAllByFeeRuleIdOrderByUpperBoundAsc(UUID feeRuleId);

    List<FeeTierEntity> saveAll(Iterable<FeeTierEntity> tiers);
}
