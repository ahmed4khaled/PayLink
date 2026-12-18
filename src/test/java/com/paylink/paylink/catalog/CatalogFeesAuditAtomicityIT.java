package com.paylink.paylink.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort.BillerChange;
import com.paylink.paylink.catalog.api.CatalogAdminPort.ServiceChange;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import com.paylink.paylink.fees.api.FeeConfigurationPort;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = PaylinkApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CatalogFeesAuditAtomicityIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private CatalogAdminPort catalog;
    @Autowired private FeeConfigurationPort fees;
    @Autowired private JdbcTemplate jdbc;

    @MockitoBean
    private AuditPort audit;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void catalogMutationRollsBackWhenAuditPersistenceFails() {
        var actor = actor();
        var biller = catalog.createBiller(new BillerChange("atomic-biller-" + UUID.randomUUID(), "Biller"), actor);
        var service = catalog.createService(new ServiceChange(biller.billerId(), "route", "Original",
                Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor);
        doThrow(new IllegalStateException("audit unavailable")).when(audit).append(any());

        assertThrows(IllegalStateException.class, () -> catalog.updateService(service.serviceId(),
                new ServiceChange(biller.billerId(), "route-new", "Changed", Optional.empty(), Optional.empty(),
                        List.of(new SubscriberField("subscriber", true, 24))), actor));

        assertEquals("Original", jdbc.queryForObject("SELECT display_name FROM biller_services WHERE service_id = ?",
                String.class, service.serviceId()));
        assertEquals("account", jdbc.queryForObject("SELECT field_name FROM service_input_fields WHERE service_id = ?",
                String.class, service.serviceId()));
    }

    @Test
    void feeMutationRollsBackWhenAuditPersistenceFails() {
        var actor = actor();
        var biller = catalog.createBiller(new BillerChange("atomic-fees-biller-" + UUID.randomUUID(), "Biller"), actor);
        var service = catalog.createService(new ServiceChange(biller.billerId(), "route", "Service",
                Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor);
        var oldRuleId = UUID.randomUUID();
        jdbc.update("INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee) VALUES (?, ?, 'FIXED', 2.50)",
                oldRuleId, service.serviceId());
        doThrow(new IllegalStateException("audit unavailable")).when(audit).append(any());
        var change = new FeeConfigurationPort.RuleChange(
                new com.paylink.paylink.catalog.api.CatalogPort.ServiceId(service.serviceId()), Optional.of(oldRuleId),
                FeeConfigurationPort.FeeKind.FIXED, Optional.of(new BigDecimal("3.00")), Optional.empty(),
                Optional.empty(), List.of());

        assertThrows(IllegalStateException.class, () -> fees.configureRule(change, actor));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM fee_rules WHERE service_id = ?",
                Integer.class, service.serviceId()));
        assertEquals(true, jdbc.queryForObject("SELECT active FROM fee_rules WHERE fee_rule_id = ?",
                Boolean.class, oldRuleId));
    }

    private static ActorContext.Authenticated actor() {
        var id = UUID.randomUUID();
        return new ActorContext.Authenticated(new AccountId(id), AccountRole.ADMIN,
                new CorrelationId(UUID.randomUUID()));
    }
}
