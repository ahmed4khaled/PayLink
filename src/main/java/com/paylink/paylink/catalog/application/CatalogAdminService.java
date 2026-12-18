package com.paylink.paylink.catalog.application;

import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.catalog.api.CatalogAdminPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort.BillerChange;
import com.paylink.paylink.catalog.api.CatalogAdminPort.ServiceChange;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catalog-owned configuration writes; IDs remain stable and retired entries are deactivated. */
@Service
public class CatalogAdminService implements CatalogAdminPort {
    private final BillerRepository billers;
    private final BillerServiceRepository services;
    private final ServiceInputFieldRepository inputFields;
    private final AuditPort audit;
    private final Clock clock;

    @Autowired
    public CatalogAdminService(BillerRepository billers, BillerServiceRepository services,
            ServiceInputFieldRepository inputFields, AuditPort audit) {
        this(billers, services, inputFields, audit, Clock.systemUTC());
    }

    CatalogAdminService(BillerRepository billers, BillerServiceRepository services,
            ServiceInputFieldRepository inputFields, AuditPort audit, Clock clock) {
        this.billers = Objects.requireNonNull(billers);
        this.services = Objects.requireNonNull(services);
        this.inputFields = Objects.requireNonNull(inputFields);
        this.audit = Objects.requireNonNull(audit);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional
    public BillerSummary createBiller(BillerChange change, ActorContext actor) {
        requireAdmin(actor);
        Objects.requireNonNull(change);
        var biller = billers.save(BillerEntity.create(UUID.randomUUID(), change.code(), change.displayName()));
        recordChange(actor, "catalog.biller.created", "biller:" + biller.getId());
        return billerView(biller);
    }

    @Override
    @Transactional
    public BillerSummary updateBiller(UUID billerId, BillerChange change, ActorContext actor) {
        requireAdmin(actor);
        Objects.requireNonNull(change);
        var biller = requireBillerForUpdate(billerId);
        biller.updateDetails(change.code(), change.displayName());
        billers.save(biller);
        recordChange(actor, "catalog.biller.updated", "biller:" + billerId);
        return billerView(biller);
    }

    @Override
    @Transactional
    public BillerSummary setBillerActive(UUID billerId, boolean active, ActorContext actor) {
        requireAdmin(actor);
        var biller = requireBillerForUpdate(billerId);
        biller.setActive(active);
        billers.save(biller);
        recordChange(actor, active ? "catalog.biller.activated" : "catalog.biller.deactivated",
                "biller:" + billerId);
        return billerView(biller);
    }

    @Override
    @Transactional
    public ServiceDetails createService(ServiceChange change, ActorContext actor) {
        requireAdmin(actor);
        Objects.requireNonNull(change);
        var biller = requireActiveBiller(change.billerId());
        var service = services.save(BillerServiceEntity.create(UUID.randomUUID(), biller,
                change.providerServiceCode(), change.displayName(), change.minimumAmount().orElse(null),
                change.maximumAmount().orElse(null)));
        replaceInputFields(service.getId(), change.subscriberFields());
        recordChange(actor, "catalog.service.created", "service:" + service.getId());
        return serviceView(service, change.subscriberFields());
    }

    @Override
    @Transactional
    public ServiceDetails updateService(UUID serviceId, ServiceChange change, ActorContext actor) {
        requireAdmin(actor);
        Objects.requireNonNull(change);
        var service = requireServiceForUpdate(serviceId);
        if (!service.getBiller().getId().equals(change.billerId())) {
            throw new IllegalArgumentException("A service cannot be reassigned to another biller");
        }
        requireActiveBiller(change.billerId());
        service.updateDefinition(change.providerServiceCode(), change.displayName(),
                change.minimumAmount().orElse(null), change.maximumAmount().orElse(null));
        services.save(service);
        replaceInputFields(serviceId, change.subscriberFields());
        recordChange(actor, "catalog.service.updated", "service:" + serviceId);
        return serviceView(service, change.subscriberFields());
    }

    @Override
    @Transactional
    public ServiceDetails setServiceActive(UUID serviceId, boolean active, ActorContext actor) {
        requireAdmin(actor);
        var service = requireServiceForUpdate(serviceId);
        service.setActive(active);
        services.save(service);
        var fields = inputFields.findAllByServiceIdOrderByFieldName(serviceId).stream()
                .map(CatalogAdminService::toField).toList();
        recordChange(actor, active ? "catalog.service.activated" : "catalog.service.deactivated",
                "service:" + serviceId);
        return serviceView(service, fields);
    }

    private BillerEntity requireBiller(UUID billerId) {
        return billers.findById(Objects.requireNonNull(billerId))
                .orElseThrow(() -> new NoSuchElementException("Unknown biller: " + billerId));
    }

    private BillerEntity requireBillerForUpdate(UUID billerId) {
        return billers.findForUpdate(Objects.requireNonNull(billerId))
                .orElseThrow(() -> new NoSuchElementException("Unknown biller: " + billerId));
    }

    private BillerEntity requireActiveBiller(UUID billerId) {
        var biller = requireBiller(billerId);
        if (!biller.isActive()) {
            throw new IllegalStateException("Cannot configure a service under an inactive biller");
        }
        return biller;
    }

    private BillerServiceEntity requireService(UUID serviceId) {
        return services.findById(Objects.requireNonNull(serviceId))
                .orElseThrow(() -> new NoSuchElementException("Unknown biller service: " + serviceId));
    }

    private BillerServiceEntity requireServiceForUpdate(UUID serviceId) {
        return services.findForUpdate(Objects.requireNonNull(serviceId))
                .orElseThrow(() -> new NoSuchElementException("Unknown biller service: " + serviceId));
    }

    private void replaceInputFields(UUID serviceId, List<SubscriberField> fields) {
        inputFields.deleteAllByServiceId(serviceId);
        inputFields.saveAll(fields.stream().map(field -> ServiceInputFieldEntity.create(serviceId,
                field.name(), field.required(), field.maxLength())).toList());
    }

    private static ServiceDetails serviceView(BillerServiceEntity service, List<SubscriberField> fields) {
        var biller = service.getBiller();
        return new ServiceDetails(service.getId(), biller.getId(), biller.getCode(), biller.getDisplayName(),
                service.getDisplayName(), java.util.Optional.ofNullable(service.getMinimumAmount()),
                java.util.Optional.ofNullable(service.getMaximumAmount()), fields);
    }

    private static BillerSummary billerView(BillerEntity biller) {
        return new BillerSummary(biller.getId(), biller.getCode(), biller.getDisplayName());
    }

    private static SubscriberField toField(ServiceInputFieldEntity field) {
        return new SubscriberField(field.getFieldName(), field.isRequired(), field.getMaxLength());
    }

    private void recordChange(ActorContext actor, String action, String reference) {
        audit.append(new AuditFact(UUID.randomUUID(), actor, action, "admin.catalog.change", clock.instant(),
                "catalog", reference, java.util.Optional.empty()));
    }

    private static void requireAdmin(ActorContext actor) {
        if (!(actor instanceof ActorContext.Authenticated authenticated)
                || authenticated.role() != AccountRole.ADMIN) {
            throw new SecurityException("Catalog changes require an authenticated administrator");
        }
    }
}
