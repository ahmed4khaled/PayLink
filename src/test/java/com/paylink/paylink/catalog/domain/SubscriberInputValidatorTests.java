package com.paylink.paylink.catalog.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import org.junit.jupiter.api.Test;

class SubscriberInputValidatorTests {
    private static final ServiceId SERVICE_ID = new ServiceId(
            UUID.fromString("10000000-0000-0000-0000-000000000001"));
    private final SubscriberInputValidator validator = new SubscriberInputValidator();

    @Test
    void acceptsCompleteValidInput() {
        var service = service(
                new SubscriberField("accountNumber", true, 12),
                new SubscriberField("customerName", true, 40));

        assertDoesNotThrow(() -> validator.validate(service,
                Map.of("accountNumber", "001234", "customerName", "Basmala")));
    }

    @Test
    void rejectsMissingRequiredField() {
        var service = service(
                new SubscriberField("accountNumber", true, 12),
                new SubscriberField("reference", false, 20));

        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service, Map.of("reference", "abc")));

        assertEquals("Missing required subscriber field: accountNumber", error.getMessage());
    }

    @Test
    void rejectsNullRequiredValue() {
        var input = new HashMap<String, String>();
        input.put("accountNumber", null);

        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service(new SubscriberField("accountNumber", true, 12)), input));

        assertEquals("Required subscriber field is null: accountNumber", error.getMessage());
    }

    @Test
    void rejectsBlankRequiredValue() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service(new SubscriberField("accountNumber", true, 12)),
                        Map.of("accountNumber", " \t")));

        assertEquals("Required subscriber field is blank: accountNumber", error.getMessage());
    }

    @Test
    void rejectsValueLongerThanServiceFieldMaximum() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service(new SubscriberField("accountNumber", true, 5)),
                        Map.of("accountNumber", "123456")));

        assertEquals("Subscriber field exceeds maximum length: accountNumber", error.getMessage());
    }

    @Test
    void allowsOptionalFieldToBeOmitted() {
        var service = service(
                new SubscriberField("accountNumber", true, 12),
                new SubscriberField("reference", false, 20));

        assertDoesNotThrow(() -> validator.validate(service, Map.of("accountNumber", "001234")));
    }

    @Test
    void acceptsValidSuppliedOptionalField() {
        var service = service(
                new SubscriberField("accountNumber", true, 12),
                new SubscriberField("reference", false, 20));

        assertDoesNotThrow(() -> validator.validate(service,
                Map.of("accountNumber", "001234", "reference", "ref-123")));
    }

    @Test
    void acceptsValueAtServiceFieldMaximumLength() {
        var service = service(new SubscriberField("accountNumber", true, 6));

        assertDoesNotThrow(() -> validator.validate(service, Map.of("accountNumber", "123456")));
    }

    @Test
    void rejectsFieldsNotDefinedByService() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service(new SubscriberField("accountNumber", true, 12)),
                        Map.of("accountNumber", "001234", "unknownField", "abc")));

        assertEquals("Unknown subscriber field: unknownField", error.getMessage());
    }

    @Test
    void keepsEmptyInputInvalidWhenAllServiceFieldsAreOptional() {
        var service = service(new SubscriberField("reference", false, 20));

        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service, Map.of()));

        assertEquals("Invalid subscriber field count", error.getMessage());
    }

    @Test
    void doesNotTrimOptionalValuesAndAppliesGeneralValueContract() {
        var service = service(
                new SubscriberField("accountNumber", true, 12),
                new SubscriberField("reference", false, 20));

        var error = assertThrows(IllegalArgumentException.class,
                () -> validator.validate(service, Map.of("accountNumber", "001234", "reference", " abc ")));

        assertEquals("Invalid subscriber value", error.getMessage());
    }

    private static ServiceDefinition service(SubscriberField... fields) {
        return new ServiceDefinition(SERVICE_ID, "ElectroCo", "electricity", true, List.of(fields));
    }
}
