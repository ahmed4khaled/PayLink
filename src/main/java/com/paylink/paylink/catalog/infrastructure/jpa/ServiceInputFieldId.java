package com.paylink.paylink.catalog.infrastructure.jpa;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class ServiceInputFieldId implements Serializable {
    private UUID serviceId;
    private String fieldName;

    public ServiceInputFieldId() {
    }

    public ServiceInputFieldId(UUID serviceId, String fieldName) {
        this.serviceId = serviceId;
        this.fieldName = fieldName;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ServiceInputFieldId id)) {
            return false;
        }
        return Objects.equals(serviceId, id.serviceId) && Objects.equals(fieldName, id.fieldName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serviceId, fieldName);
    }
}