package com.paylink.paylink.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.catalog.api.CatalogAdminPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort.BillerChange;
import com.paylink.paylink.catalog.api.CatalogAdminPort.ServiceChange;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.catalog.api.CatalogPort;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.infrastructure.jpa.BillerServiceRepository;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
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
            var discovery = app.getBean(CatalogDiscoveryPort.class);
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

            assertEquals(1, discovery.listActiveBillers().size());
            var visibleServices = discovery.listActiveServices(activeBiller);
            assertEquals(List.of(activeService), visibleServices.stream()
                    .map(CatalogDiscoveryPort.ServiceSummary::serviceId).toList());
            assertEquals("1.25", visibleServices.getFirst().minimumAmount().orElseThrow().toPlainString());
            assertEquals("aMeter", discovery.getService(new ServiceId(activeService))
                    .subscriberFields().getFirst().name());
            assertEquals(List.of(), discovery.listActiveServices(inactiveBiller));

            var emptyFieldsService = UUID.randomUUID();
            insertService(jdbc, emptyFieldsService, activeBiller, true, null, null);
            assertEquals(List.of(), catalog.getService(new ServiceId(emptyFieldsService)).subscriberFields());
        }
    }

    @Test
    void adminCatalogWritesPersistAuditAndDeactivateWithoutDeletingHistory() {
        try (var app = new SpringApplicationBuilder(PaylinkApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword())) {
            var jdbc = app.getBean(JdbcTemplate.class);
            var adminId = UUID.randomUUID();
            jdbc.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) "
                    + "VALUES (?, ?, 'Catalog Admin', 'ADMIN')", adminId,
                    "+201" + Long.toUnsignedString(adminId.getLeastSignificantBits()));
            var actor = new ActorContext.Authenticated(new AccountId(adminId), AccountRole.ADMIN,
                    new CorrelationId(UUID.randomUUID()));
            var admin = app.getBean(CatalogAdminPort.class);
            var discovery = app.getBean(CatalogDiscoveryPort.class);

            var biller = admin.createBiller(new BillerChange("admin-electric-" + adminId, "Admin Electricity"), actor);
            var service = admin.createService(new ServiceChange(biller.billerId(), "residential", "Residential",
                    java.util.Optional.of(new java.math.BigDecimal("5.00")),
                    java.util.Optional.of(new java.math.BigDecimal("1000.00")),
                    List.of(new CatalogPort.SubscriberField("account", true, 32))), actor);
            admin.setServiceActive(service.serviceId(), false, actor);

            assertEquals(List.of(), discovery.listActiveServices(biller.billerId()));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM biller_services WHERE service_id = ?",
                    Integer.class, service.serviceId()));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM service_input_fields WHERE service_id = ?",
                    Integer.class, service.serviceId()));
            assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries "
                    + "WHERE actor_account_id = ?", Integer.class, adminId));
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
