package com.paylink.paylink.catalog.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldEntity;
import com.paylink.paylink.catalog.infrastructure.jpa.ServiceInputFieldRepository;
import org.junit.jupiter.api.Test;

class CatalogServiceTests {
    private static final UUID SERVICE_UUID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final ServiceId SERVICE_ID = new ServiceId(SERVICE_UUID);

    @Test
    void returnsActiveServiceAndItsOrderedSubscriberSchemaWithoutChangingItsId() {
        var activeService = service(true, biller(true));
        var fields = mock(ServiceInputFieldRepository.class);
        var storedFields = List.of(field("zAccount", false, 32), field("aMeter", true, 64));
        when(fields.findAllByServiceIdOrderByFieldName(SERVICE_UUID)).thenReturn(storedFields);
        var catalog = catalog(Optional.of(activeService), fields);

        var result = catalog.getService(SERVICE_ID);

        assertEquals(SERVICE_ID, result.serviceId());
        assertEquals("TestBiller", result.billerCode());
        assertEquals("electricity", result.providerServiceCode());
        assertEquals(true, result.active());
        assertEquals(List.of("aMeter", "zAccount"), result.subscriberFields().stream()
                .map(field -> field.name()).toList());
        assertEquals(true, result.subscriberFields().getFirst().required());
        assertEquals(64, result.subscriberFields().getFirst().maxLength());
    }

    @Test
    void reportsUnknownServiceWithItsIdentifier() {
        var catalog = catalog(Optional.empty(), mock(ServiceInputFieldRepository.class));

        var error = assertThrows(NoSuchElementException.class, () -> catalog.getService(SERVICE_ID));

        assertEquals("Unknown biller service: " + SERVICE_UUID, error.getMessage());
    }

    @Test
    void refusesInactiveService() {
        var catalog = catalog(Optional.of(service(false, biller(true))), mock(ServiceInputFieldRepository.class));

        var error = assertThrows(IllegalStateException.class, () -> catalog.getService(SERVICE_ID));

        assertEquals("Biller service is inactive", error.getMessage());
    }

    @Test
    void refusesServiceWhoseBillerIsInactive() {
        var catalog = catalog(Optional.of(service(true, biller(false))), mock(ServiceInputFieldRepository.class));

        var error = assertThrows(IllegalStateException.class, () -> catalog.getService(SERVICE_ID));

        assertEquals("Biller is inactive", error.getMessage());
    }

    @Test
    void reportsEmptyStoredSchemaInsteadOfConstructingInvalidContract() {
        var inputFields = mock(ServiceInputFieldRepository.class);
        when(inputFields.findAllByServiceIdOrderByFieldName(SERVICE_UUID)).thenReturn(List.of());
        var catalog = catalog(Optional.of(service(true, biller(true))), inputFields);

        var error = assertThrows(IllegalStateException.class, () -> catalog.getService(SERVICE_ID));

        assertEquals("Service has no subscriber fields; CatalogPort requires at least one", error.getMessage());
    }

    @Test
    void validatesSubscriberFieldsThroughCatalogPortUsingCatalogRules() {
        var catalog = catalog(Optional.empty(), mock(ServiceInputFieldRepository.class));
        var definition = new ServiceDefinition(SERVICE_ID, "ElectroCo", "electricity", true,
                List.of(new SubscriberField("meterNumber", true, 12)));

        catalog.validateSubscriberFields(definition, Map.of("meterNumber", "001234"));

        var missing = assertThrows(IllegalArgumentException.class,
                () -> catalog.validateSubscriberFields(definition, Map.of("other", "123")));
        assertEquals("Missing required subscriber field: meterNumber", missing.getMessage());

        var tooLong = assertThrows(IllegalArgumentException.class,
                () -> catalog.validateSubscriberFields(definition, Map.of("meterNumber", "1234567890123")));
        assertEquals("Subscriber field exceeds maximum length: meterNumber", tooLong.getMessage());
    }

    private static CatalogService catalog(Optional<BillerServiceEntity> service,
            ServiceInputFieldRepository fields) {
        var services = mock(BillerServiceRepository.class);
        when(services.findById(SERVICE_UUID)).thenReturn(service);
        return new CatalogService(() -> services, () -> fields);
    }

    private static BillerEntity biller(boolean active) {
        var biller = mock(BillerEntity.class);
        when(biller.getCode()).thenReturn("TestBiller");
        when(biller.isActive()).thenReturn(active);
        return biller;
    }

    private static BillerServiceEntity service(boolean active, BillerEntity biller) {
        var service = mock(BillerServiceEntity.class);
        when(service.isActive()).thenReturn(active);
        when(service.getBiller()).thenReturn(biller);
        when(service.getProviderServiceCode()).thenReturn("electricity");
        return service;
    }

    private static ServiceInputFieldEntity field(String name, boolean required, int maxLength) {
        var field = mock(ServiceInputFieldEntity.class);
        when(field.getFieldName()).thenReturn(name);
        when(field.isRequired()).thenReturn(required);
        when(field.getMaxLength()).thenReturn(maxLength);
        return field;
    }
}
