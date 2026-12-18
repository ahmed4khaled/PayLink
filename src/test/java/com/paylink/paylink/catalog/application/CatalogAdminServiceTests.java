package com.paylink.paylink.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort.BillerChange;
import com.paylink.paylink.catalog.api.CatalogAdminPort.ServiceChange;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;

class CatalogAdminServiceTests {
    private static final UUID BILLER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SERVICE_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final ActorContext.Authenticated ADMIN = new ActorContext.Authenticated(
            new AccountId(UUID.fromString("30000000-0000-0000-0000-000000000003")), AccountRole.ADMIN,
            new CorrelationId(UUID.fromString("40000000-0000-0000-0000-000000000004")));

    @Test
    void createsBillerAndAppendsAuditInSameUseCase() {
        var billers = mock(BillerRepository.class);
        when(billers.save(any())).thenAnswer(call -> call.getArgument(0));
        var audit = mock(AuditPort.class);
        var admin = admin(billers, mock(BillerServiceRepository.class), mock(ServiceInputFieldRepository.class), audit);

        var result = admin.createBiller(new BillerChange("electric", "Electricity"), ADMIN);

        assertEquals("Electricity", result.displayName());
        verify(billers).save(any(BillerEntity.class));
        verify(audit).append(any());
    }

    @Test
    void rejectsNonAdminCatalogMutationsBeforeWriting() {
        var billers = mock(BillerRepository.class);
        var audit = mock(AuditPort.class);
        var admin = admin(billers, mock(BillerServiceRepository.class), mock(ServiceInputFieldRepository.class), audit);
        var customer = new ActorContext.Authenticated(ADMIN.accountId(), AccountRole.CUSTOMER,
                ADMIN.correlationId());

        assertThrows(SecurityException.class,
                () -> admin.createBiller(new BillerChange("electric", "Electricity"), customer));

        verify(billers, never()).save(any());
        verify(audit, never()).append(any());
    }

    @Test
    void preservesServiceIdentityAndReplacesInputRulesOnUpdate() {
        var billers = mock(BillerRepository.class);
        var biller = mock(BillerEntity.class);
        when(billers.findById(BILLER_ID)).thenReturn(Optional.of(biller));
        when(biller.isActive()).thenReturn(true);
        when(biller.getId()).thenReturn(BILLER_ID);
        when(biller.getCode()).thenReturn("electric");
        when(biller.getDisplayName()).thenReturn("Electricity");
        var services = mock(BillerServiceRepository.class);
        var existing = mock(BillerServiceEntity.class);
        when(services.findForUpdate(SERVICE_ID)).thenReturn(Optional.of(existing));
        when(existing.getId()).thenReturn(SERVICE_ID);
        when(existing.getBiller()).thenReturn(biller);
        when(existing.getDisplayName()).thenReturn("Residential");
        when(existing.getMinimumAmount()).thenReturn(null);
        when(existing.getMaximumAmount()).thenReturn(null);
        when(services.save(existing)).thenReturn(existing);
        var fields = mock(ServiceInputFieldRepository.class);
        when(fields.findAllByServiceIdOrderByFieldName(SERVICE_ID)).thenReturn(java.util.List.of());
        var audit = mock(AuditPort.class);
        var admin = admin(billers, services, fields, audit);
        var change = new ServiceChange(BILLER_ID, "residential-v2", "Residential",
                Optional.empty(), Optional.empty(), java.util.List.of(
                        new com.paylink.paylink.catalog.api.CatalogPort.SubscriberField("account", true, 32)));

        assertEquals(SERVICE_ID, admin.updateService(SERVICE_ID, change, ADMIN).serviceId());

        verify(fields).deleteAllByServiceId(SERVICE_ID);
        verify(fields).saveAll(any());
        verify(audit).append(any());
    }

    @Test
    void allowsAServiceWithoutSubscriberFields() {
        var change = new ServiceChange(BILLER_ID, "fixed-route", "Fixed Service",
                Optional.empty(), Optional.empty(), java.util.List.of());

        assertEquals(java.util.List.of(), change.subscriberFields());
    }

    @Test
    void rejectsDuplicateAndMalformedSubscriberDefinitions() {
        var duplicate = java.util.List.of(
                new com.paylink.paylink.catalog.api.CatalogPort.SubscriberField("account", true, 32),
                new com.paylink.paylink.catalog.api.CatalogPort.SubscriberField("account", false, 12));

        assertThrows(IllegalArgumentException.class, () -> new ServiceChange(BILLER_ID, "route", "Service",
                Optional.empty(), Optional.empty(), duplicate));
        assertThrows(IllegalArgumentException.class,
                () -> new com.paylink.paylink.catalog.api.CatalogPort.SubscriberField("invalid name", true, 32));
    }

    @Test
    void rejectsServiceReassignmentBeforeChangingTheDefinition() {
        var billers = mock(BillerRepository.class);
        var originalBiller = mock(BillerEntity.class);
        when(originalBiller.getId()).thenReturn(BILLER_ID);
        var otherBillerId = UUID.fromString("50000000-0000-0000-0000-000000000005");
        var services = mock(BillerServiceRepository.class);
        var existing = mock(BillerServiceEntity.class);
        when(services.findForUpdate(SERVICE_ID)).thenReturn(Optional.of(existing));
        when(existing.getId()).thenReturn(SERVICE_ID);
        when(existing.getBiller()).thenReturn(originalBiller);
        var admin = admin(billers, services, mock(ServiceInputFieldRepository.class), mock(AuditPort.class));
        var change = new ServiceChange(otherBillerId, "different-route", "Service",
                Optional.empty(), Optional.empty(), java.util.List.of());

        assertThrows(IllegalArgumentException.class, () -> admin.updateService(SERVICE_ID, change, ADMIN));

        verify(existing, never()).updateDefinition(any(), any(), any(), any());
        verify(services, never()).save(any());
    }

    private static CatalogAdminService admin(BillerRepository billers, BillerServiceRepository services,
            ServiceInputFieldRepository fields, AuditPort audit) {
        return new CatalogAdminService(billers, services, fields, audit);
    }
}
