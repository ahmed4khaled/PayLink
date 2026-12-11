package com.paylink.paylink.catalog.api;

import java.util.List;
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
            if (subscriberFields.isEmpty() || subscriberFields.size() > 16
                    || distinct != subscriberFields.size()) {
                throw new IllegalArgumentException("Invalid subscriber schema");
            }
        }
    }
}
