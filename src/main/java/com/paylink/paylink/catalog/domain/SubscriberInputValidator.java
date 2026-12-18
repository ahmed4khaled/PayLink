package com.paylink.paylink.catalog.domain;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.shared.ContractValues;

/** Validates subscriber values against the schema returned by Catalog. */
public final class SubscriberInputValidator {
    public void validate(ServiceDefinition service, Map<String, String> values) {
        Objects.requireNonNull(service, "serviceDefinition");
        if (values == null) {
            throw new IllegalArgumentException("Subscriber fields are required");
        }

        var fieldsByName = new HashMap<String, SubscriberField>();
        service.subscriberFields().forEach(field -> fieldsByName.put(field.name(), field));
        for (var field : service.subscriberFields()) {
            if (field.required() && !values.containsKey(field.name())) {
                throw new IllegalArgumentException("Missing required subscriber field: " + field.name());
            }
            if (field.required() && values.get(field.name()) == null) {
                throw new IllegalArgumentException("Required subscriber field is null: " + field.name());
            }
            if (field.required() && values.get(field.name()).isBlank()) {
                throw new IllegalArgumentException("Required subscriber field is blank: " + field.name());
            }
        }

        if (values.keySet().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Invalid subscriber field name");
        }
        var unknownField = values.keySet().stream()
                .filter(name -> !fieldsByName.containsKey(name))
                .sorted(Comparator.naturalOrder())
                .findFirst();
        if (unknownField.isPresent()) {
            throw new IllegalArgumentException("Unknown subscriber field: " + unknownField.get());
        }
        for (var entry : values.entrySet()) {
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("Subscriber field value is null: " + entry.getKey());
            }
        }

        var validatedValues = ContractValues.subscriberFields(values);
        for (var field : service.subscriberFields()) {
            var value = validatedValues.get(field.name());
            if (value != null && value.length() > field.maxLength()) {
                throw new IllegalArgumentException("Subscriber field exceeds maximum length: " + field.name());
            }
        }
    }
}
