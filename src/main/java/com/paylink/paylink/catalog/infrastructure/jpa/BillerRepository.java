package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.Repository;

public interface BillerRepository extends Repository<BillerEntity, UUID> {
    java.util.Optional<BillerEntity> findById(UUID id);

    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("select biller from BillerEntity biller where biller.id = :id")
    java.util.Optional<BillerEntity> findForUpdate(@Param("id") UUID id);

    BillerEntity save(BillerEntity biller);

    List<BillerEntity> findAllByActiveTrueOrderByDisplayNameAscIdAsc();
}
