package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "service_input_fields")
@IdClass(ServiceInputFieldId.class)
public class ServiceInputFieldEntity {
    @Id
    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Id
    @Column(name = "field_name", nullable = false, length = 64)
    private String fieldName;

    @Column(name = "required", nullable = false)
    private boolean required;

    @Column(name = "max_length", nullable = false)
    private short maxLength;

    protected ServiceInputFieldEntity() {
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public String getFieldName() {
        return fieldName;
    }

    public boolean isRequired() {
        return required;
    }

    public int getMaxLength() {
        return maxLength;
    }
}