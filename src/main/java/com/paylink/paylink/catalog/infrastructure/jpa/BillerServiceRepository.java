package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;

public interface BillerServiceRepository extends Repository<BillerServiceEntity, UUID> {
    @EntityGraph(attributePaths = "biller")
    Optional<BillerServiceEntity> findById(UUID id);
}