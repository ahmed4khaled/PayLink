package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface ServiceInputFieldRepository extends Repository<ServiceInputFieldEntity, ServiceInputFieldId> {
    List<ServiceInputFieldEntity> findAllByServiceIdOrderByFieldName(UUID serviceId);

    List<ServiceInputFieldEntity> saveAll(Iterable<ServiceInputFieldEntity> fields);

    void deleteAllByServiceId(UUID serviceId);
}
