package com.paylink.paylink.catalog.application;

import java.util.Comparator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.catalog.domain.SubscriberInputValidator;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogService implements CatalogPort {
    private final Supplier<BillerServiceRepository> services;
    private final Supplier<ServiceInputFieldRepository> inputFields;
    private final SubscriberInputValidator subscriberInputValidator = new SubscriberInputValidator();

    @Autowired
    public CatalogService(ObjectProvider<BillerServiceRepository> services,
            ObjectProvider<ServiceInputFieldRepository> inputFields) {
        this(services::getIfAvailable, inputFields::getIfAvailable);
    }

    CatalogService(Supplier<BillerServiceRepository> services, Supplier<ServiceInputFieldRepository> inputFields) {
        this.services = services;
        this.inputFields = inputFields;
    }

    @Override
    @Transactional(readOnly = true)
    public ServiceDefinition getService(ServiceId serviceId) {
        var service = findService(serviceId);
        if (!service.isActive()) {
            throw new IllegalStateException("Biller service is inactive");
        }
        var biller = Objects.requireNonNull(service.getBiller(), "Biller service has no associated biller");
        if (!biller.isActive()) {
            throw new IllegalStateException("Biller is inactive");
        }
        var fieldRepository = inputFields.get();
        if (fieldRepository == null) {
            throw new IllegalStateException("Catalog persistence is not configured");
        }
        var storedFields = fieldRepository.findAllByServiceIdOrderByFieldName(serviceId.value());
        if (storedFields.isEmpty()) {
            throw new IllegalStateException(
                    "Service has no subscriber fields; CatalogPort requires at least one");
        }
        var fields = storedFields.stream()
                .sorted(Comparator.comparing(field -> field.getFieldName()))
                .map(field -> new SubscriberField(field.getFieldName(), field.isRequired(), field.getMaxLength()))
                .toList();
        try {
            return new ServiceDefinition(serviceId, biller.getCode(), service.getProviderServiceCode(), true, fields);
        } catch (IllegalArgumentException invalidSchema) {
            throw new IllegalStateException("Biller service has an invalid subscriber schema", invalidSchema);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public UUID getBillerId(ServiceId serviceId) {
        return findService(serviceId).getBiller().getId();
    }

    @Override
    public void validateSubscriberFields(ServiceDefinition service, Map<String, String> subscriberFields) {
        subscriberInputValidator.validate(service, subscriberFields);
    }

    private BillerServiceEntity findService(ServiceId serviceId) {
        Objects.requireNonNull(serviceId);
        var serviceRepository = services.get();
        if (serviceRepository == null) {
            throw new IllegalStateException("Catalog persistence is not configured");
        }
        return serviceRepository.findById(serviceId.value())
                .orElseThrow(() -> new NoSuchElementException("Unknown biller service: " + serviceId.value()));
    }
}
