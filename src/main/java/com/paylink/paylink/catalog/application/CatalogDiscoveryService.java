package com.paylink.paylink.catalog.application;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceSummary;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only customer discovery; all returned values are API records rather than persistence entities. */
@Service
public class CatalogDiscoveryService implements CatalogDiscoveryPort {
    private final BillerRepository billers;
    private final BillerServiceRepository services;
    private final ServiceInputFieldRepository inputFields;

    public CatalogDiscoveryService(BillerRepository billers, BillerServiceRepository services,
            ServiceInputFieldRepository inputFields) {
        this.billers = Objects.requireNonNull(billers);
        this.services = Objects.requireNonNull(services);
        this.inputFields = Objects.requireNonNull(inputFields);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BillerSummary> listActiveBillers() {
        return billers.findAllByActiveTrueOrderByDisplayNameAscIdAsc().stream()
                .map(biller -> new BillerSummary(biller.getId(), biller.getCode(), biller.getDisplayName()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ServiceSummary> listActiveServices(UUID billerId) {
        Objects.requireNonNull(billerId);
        return services.findAllByBiller_IdAndActiveTrueAndBiller_ActiveTrueOrderByDisplayNameAscIdAsc(billerId).stream()
                .map(service -> new ServiceSummary(service.getId(), service.getBiller().getId(),
                        service.getDisplayName(), java.util.Optional.ofNullable(service.getMinimumAmount()),
                        java.util.Optional.ofNullable(service.getMaximumAmount())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ServiceDetails getService(ServiceId serviceId) {
        Objects.requireNonNull(serviceId);
        var service = services.findByIdAndActiveTrueAndBiller_ActiveTrue(serviceId.value())
                .orElseThrow(() -> new NoSuchElementException("Unknown active biller service: " + serviceId.value()));
        var biller = Objects.requireNonNull(service.getBiller(), "Biller service has no associated biller");
        var fields = inputFields.findAllByServiceIdOrderByFieldName(serviceId.value()).stream()
                .sorted(Comparator.comparing(field -> field.getFieldName()))
                .map(field -> new SubscriberField(field.getFieldName(), field.isRequired(), field.getMaxLength()))
                .toList();
        return new ServiceDetails(service.getId(), biller.getId(), biller.getCode(), biller.getDisplayName(),
                service.getDisplayName(), java.util.Optional.ofNullable(service.getMinimumAmount()),
                java.util.Optional.ofNullable(service.getMaximumAmount()), fields);
    }
}
