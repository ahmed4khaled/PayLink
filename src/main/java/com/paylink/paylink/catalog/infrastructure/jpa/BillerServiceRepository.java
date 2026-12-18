package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.Repository;

public interface BillerServiceRepository extends Repository<BillerServiceEntity, UUID> {
    @EntityGraph(attributePaths = "biller")
    Optional<BillerServiceEntity> findById(UUID id);

    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @EntityGraph(attributePaths = "biller")
    @Query("select service from BillerServiceEntity service where service.id = :id")
    Optional<BillerServiceEntity> findForUpdate(@Param("id") UUID id);

    @EntityGraph(attributePaths = "biller")
    Optional<BillerServiceEntity> findByIdAndActiveTrueAndBiller_ActiveTrue(UUID id);

    @EntityGraph(attributePaths = "biller")
    List<BillerServiceEntity> findAllByBiller_IdAndActiveTrueAndBiller_ActiveTrueOrderByDisplayNameAscIdAsc(
            UUID billerId);

    BillerServiceEntity save(BillerServiceEntity service);
}
