package com.paylink.paylink.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
class CatalogPersistenceIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Test
    void loadsCatalogPortDefinitionAndMappingsFromPostgresRows() {
        try (var app = new SpringApplicationBuilder(PaylinkApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword())) {
            var jdbc = app.getBean(JdbcTemplate.class);
            var catalog = app.getBean(CatalogPort.class);
            var services = app.getBean(BillerServiceRepository.class);

            var activeBiller = UUID.randomUUID();
            var activeService = UUID.randomUUID();
            insertBiller(jdbc, activeBiller, true);
            insertService(jdbc, activeService, activeBiller, true, "1.25", "900.00");
            insertField(jdbc, activeService, "zAccount", false, 32);
            insertField(jdbc, activeService, "aMeter", true, 64);

            var definition = catalog.getService(new ServiceId(activeService));
            assertEquals(new ServiceId(activeService), definition.serviceId());
            assertEquals("catalog-" + activeBiller, definition.billerCode());
            assertEquals("provider-" + activeService, definition.providerServiceCode());
            assertEquals(List.of("aMeter", "zAccount"), definition.subscriberFields().stream()
                    .map(field -> field.name()).toList());
            assertEquals(true, definition.subscriberFields().getFirst().required());
            assertEquals(64, definition.subscriberFields().getFirst().maxLength());
            var persistedService = services.findById(activeService).orElseThrow();
            assertEquals("1.25", persistedService.getMinimumAmount().toPlainString());
            assertEquals("900.00", persistedService.getMaximumAmount().toPlainString());

            var inactiveService = UUID.randomUUID();
            insertService(jdbc, inactiveService, activeBiller, false, null, null);
            assertEquals("Biller service is inactive", assertThrows(IllegalStateException.class,
                    () -> catalog.getService(new ServiceId(inactiveService))).getMessage());

            var inactiveBiller = UUID.randomUUID();
            var inactiveBillerService = UUID.randomUUID();
            insertBiller(jdbc, inactiveBiller, false);
            insertService(jdbc, inactiveBillerService, inactiveBiller, true, null, null);
            assertEquals("Biller is inactive", assertThrows(IllegalStateException.class,
                    () -> catalog.getService(new ServiceId(inactiveBillerService))).getMessage());

            var emptyFieldsService = UUID.randomUUID();
            insertService(jdbc, emptyFieldsService, activeBiller, true, null, null);
            assertEquals("Service has no subscriber fields; CatalogPort requires at least one",
                    assertThrows(IllegalStateException.class,
                            () -> catalog.getService(new ServiceId(emptyFieldsService))).getMessage());
        }
    }

    private static void insertBiller(JdbcTemplate jdbc, UUID billerId, boolean active) {
        jdbc.update("INSERT INTO billers (biller_id, code, display_name, active) VALUES (?, ?, ?, ?)",
                billerId, "catalog-" + billerId, "Catalog " + billerId, active);
    }

    private static void insertService(JdbcTemplate jdbc, UUID serviceId, UUID billerId, boolean active,
            String minimumAmount, String maximumAmount) {
        jdbc.update("""
                INSERT INTO biller_services
                    (service_id, biller_id, provider_service_code, display_name, active, minimum_amount, maximum_amount)
                VALUES (?, ?, ?, ?, ?, CAST(? AS numeric), CAST(? AS numeric))
                """, serviceId, billerId, "provider-" + serviceId, "Service " + serviceId, active,
                minimumAmount, maximumAmount);
    }

    private static void insertField(JdbcTemplate jdbc, UUID serviceId, String name, boolean required, int maxLength) {
        jdbc.update("""
                INSERT INTO service_input_fields (service_id, field_name, required, max_length)
                VALUES (?, ?, ?, ?)
                """, serviceId, name, required, maxLength);
    }
}