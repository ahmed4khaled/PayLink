package com.paylink.paylink.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import org.junit.jupiter.api.Test;

class CatalogDiscoveryTests {
    private static final UUID BILLER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SERVICE_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");

    @Test
    void listsOnlyActiveBillersAndActiveServicesForCustomerDiscovery() {
        var billers = mock(BillerRepository.class);
        var services = mock(BillerServiceRepository.class);
        var biller = mock(BillerEntity.class);
        var service = mock(BillerServiceEntity.class);
        when(billers.findAllByActiveTrueOrderByDisplayNameAscIdAsc()).thenReturn(List.of(biller));
        when(biller.getId()).thenReturn(BILLER_ID);
        when(biller.getCode()).thenReturn("ElectricCo");
        when(biller.getDisplayName()).thenReturn("Electricity");
        when(services.findAllByBiller_IdAndActiveTrueAndBiller_ActiveTrueOrderByDisplayNameAscIdAsc(BILLER_ID))
                .thenReturn(List.of(service));
        when(service.getId()).thenReturn(SERVICE_ID);
        when(service.getBiller()).thenReturn(biller);
        when(service.getDisplayName()).thenReturn("Residential");
        when(service.getMinimumAmount()).thenReturn(new BigDecimal("5.00"));
        when(service.getMaximumAmount()).thenReturn(new BigDecimal("10000.00"));
        var discovery = discovery(billers, services, mock(ServiceInputFieldRepository.class));

        var visibleBillers = discovery.listActiveBillers();
        var visibleServices = discovery.listActiveServices(BILLER_ID);

        assertEquals("Electricity", visibleBillers.getFirst().displayName());
        assertEquals(BILLER_ID, visibleServices.getFirst().billerId());
        assertEquals(new BigDecimal("5.00"), visibleServices.getFirst().minimumAmount().orElseThrow());
        assertEquals(new BigDecimal("10000.00"), visibleServices.getFirst().maximumAmount().orElseThrow());
    }

    @Test
    void returnsCustomerSafeServiceDetailsAndOrderedInputRules() {
        var billers = mock(BillerRepository.class);
        var services = mock(BillerServiceRepository.class);
        var fields = mock(ServiceInputFieldRepository.class);
        var biller = mock(BillerEntity.class);
        var service = mock(BillerServiceEntity.class);
        when(services.findByIdAndActiveTrueAndBiller_ActiveTrue(SERVICE_ID)).thenReturn(Optional.of(service));
        when(service.getId()).thenReturn(SERVICE_ID);
        when(service.getBiller()).thenReturn(biller);
        when(service.getDisplayName()).thenReturn("Residential");
        when(service.getMinimumAmount()).thenReturn(null);
        when(service.getMaximumAmount()).thenReturn(null);
        when(biller.getId()).thenReturn(BILLER_ID);
        when(biller.getCode()).thenReturn("ElectricCo");
        when(biller.getDisplayName()).thenReturn("Electricity");
        var zField = mock(ServiceInputFieldEntity.class);
        var aField = mock(ServiceInputFieldEntity.class);
        when(zField.getFieldName()).thenReturn("zAccount");
        when(zField.isRequired()).thenReturn(false);
        when(zField.getMaxLength()).thenReturn(32);
        when(aField.getFieldName()).thenReturn("aMeter");
        when(aField.isRequired()).thenReturn(true);
        when(aField.getMaxLength()).thenReturn(64);
        when(fields.findAllByServiceIdOrderByFieldName(SERVICE_ID)).thenReturn(List.of(zField, aField));
        var discovery = discovery(billers, services, fields);

        var result = discovery.getService(new ServiceId(SERVICE_ID));

        assertEquals(List.of("aMeter", "zAccount"), result.subscriberFields().stream()
                .map(field -> field.name()).toList());
        assertEquals(true, result.subscriberFields().getFirst().required());
        assertEquals("Electricity", result.billerName());
        assertEquals(Optional.empty(), result.minimumAmount());
        assertEquals(false, result.toString().contains("providerServiceCode"));
    }

    @Test
    void returnsActiveServiceDetailsWhenSubscriberSchemaIsEmpty() {
        var billers = mock(BillerRepository.class);
        var services = mock(BillerServiceRepository.class);
        var fields = mock(ServiceInputFieldRepository.class);
        var biller = mock(BillerEntity.class);
        var service = mock(BillerServiceEntity.class);
        when(services.findByIdAndActiveTrueAndBiller_ActiveTrue(SERVICE_ID)).thenReturn(Optional.of(service));
        when(service.getId()).thenReturn(SERVICE_ID);
        when(service.getBiller()).thenReturn(biller);
        when(service.getDisplayName()).thenReturn("Fixed Route");
        when(biller.getId()).thenReturn(BILLER_ID);
        when(biller.getCode()).thenReturn("electric");
        when(biller.getDisplayName()).thenReturn("Electricity");
        when(fields.findAllByServiceIdOrderByFieldName(SERVICE_ID)).thenReturn(List.of());
        var discovery = discovery(billers, services, fields);

        var result = discovery.getService(new ServiceId(SERVICE_ID));

        assertEquals(List.of(), result.subscriberFields());
        assertEquals("Fixed Route", result.displayName());
    }

    @Test
    void treatsInactiveOrUnknownServicesAsNotFoundInCustomerDiscovery() {
        var services = mock(BillerServiceRepository.class);
        when(services.findByIdAndActiveTrueAndBiller_ActiveTrue(SERVICE_ID)).thenReturn(Optional.empty());
        var discovery = discovery(mock(BillerRepository.class), services, mock(ServiceInputFieldRepository.class));

        assertThrows(NoSuchElementException.class, () -> discovery.getService(new ServiceId(SERVICE_ID)));
    }

    private static CatalogDiscoveryService discovery(BillerRepository billers, BillerServiceRepository services,
            ServiceInputFieldRepository fields) {
        return new CatalogDiscoveryService(billers, services, fields);
    }
}
