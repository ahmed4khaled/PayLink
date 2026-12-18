package com.paylink.paylink.catalog.api;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.shared.ContractValues;

public interface CatalogPort {
    /**
     * Returns routing and subscriber requirements. Payment checks whether the service is active.
     *
     * @throws NoSuchElementException if the service is unknown
     */
    ServiceDefinition getService(ServiceId serviceId);

    /**
     * Returns the service's owning biller ID independently of routing eligibility and subscriber fields.
     *
     * @throws NoSuchElementException if the service is unknown
     */
    UUID getBillerId(ServiceId serviceId);

    /**
     * Validates subscriber values against the service definition's schema and canonical rules.
     *
     * @throws IllegalArgumentException if subscriber fields fail schema or contract validation
     */
    void validateSubscriberFields(ServiceDefinition service, Map<String, String> subscriberFields);

    /** A caller's subscriber values do not satisfy the catalog schema. */
    final class InvalidSubscriberFieldsException extends IllegalArgumentException {
        public InvalidSubscriberFieldsException(String message) { super(message); }
    }

    record ServiceId(UUID value) {
        public ServiceId {
            ContractValues.id(value);
        }
    }

    record SubscriberField(String name, boolean required, int maxLength) {
        public SubscriberField {
            ContractValues.token(name, 64);
            if (maxLength < 1 || maxLength > 128) {
                throw new IllegalArgumentException("Invalid subscriber field length");
            }
        }
    }

    record ServiceDefinition(ServiceId serviceId, String billerCode, String providerServiceCode,
            boolean active, List<SubscriberField> subscriberFields) {
        public ServiceDefinition {
            Objects.requireNonNull(serviceId);
            ContractValues.token(billerCode, 64);
            ContractValues.token(providerServiceCode, 64);
            subscriberFields = List.copyOf(subscriberFields);
            long distinct = subscriberFields.stream().map(SubscriberField::name).distinct().count();
            if (subscriberFields.size() > 16 || distinct != subscriberFields.size()) {
                throw new IllegalArgumentException("Invalid subscriber schema");
            }
        }
    }
}
