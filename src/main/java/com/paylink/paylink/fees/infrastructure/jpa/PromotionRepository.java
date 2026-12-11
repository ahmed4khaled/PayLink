package com.paylink.paylink.fees.infrastructure.jpa;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface PromotionRepository extends Repository<PromotionEntity, UUID> {
    Optional<PromotionEntity> findFirstByBillerIdAndActiveTrueAndStartsOnLessThanEqualAndEndsOnGreaterThanOrderByIdAsc(
            UUID billerId, LocalDate latestStart, LocalDate earliestEndExclusive);
}
