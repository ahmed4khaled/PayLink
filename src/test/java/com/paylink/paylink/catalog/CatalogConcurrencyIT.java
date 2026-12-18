package com.paylink.paylink.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.catalog.api.CatalogAdminPort;
import com.paylink.paylink.catalog.api.CatalogAdminPort.BillerChange;
import com.paylink.paylink.catalog.api.CatalogAdminPort.ServiceChange;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = PaylinkApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CatalogConcurrencyIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private CatalogAdminPort catalog;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void concurrentBillerUpdatesRejectOneStaleWrite() throws Exception {
        var actor = createAdmin();
        var biller = catalog.createBiller(new BillerChange("concurrency-biller-" + UUID.randomUUID(), "Initial"), actor);

        var outcomes = race(
                () -> catalog.updateBiller(biller.billerId(), new BillerChange("updated-one", "Update One"), actor),
                () -> catalog.updateBiller(biller.billerId(), new BillerChange("updated-two", "Update Two"), actor));

        assertSingleOptimisticConflict(outcomes);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE object_reference = ?",
                Integer.class, "biller:" + biller.billerId()));
    }

    @Test
    void concurrentServiceUpdatesRejectOneStaleWrite() throws Exception {
        var actor = createAdmin();
        var biller = catalog.createBiller(new BillerChange("concurrency-service-biller-" + UUID.randomUUID(), "Biller"), actor);
        var service = catalog.createService(new ServiceChange(biller.billerId(), "route", "Initial Service",
                Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor);

        var outcomes = race(
                () -> catalog.updateService(service.serviceId(), new ServiceChange(biller.billerId(), "route-one",
                        "Service One", Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor),
                () -> catalog.updateService(service.serviceId(), new ServiceChange(biller.billerId(), "route-two",
                        "Service Two", Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor));

        assertSingleOptimisticConflict(outcomes);
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE object_reference = ?",
                Integer.class, "service:" + service.serviceId()));
    }

    @Test
    void concurrentInputSchemaReplacementRejectsOneStaleWrite() throws Exception {
        var actor = createAdmin();
        var biller = catalog.createBiller(new BillerChange("concurrency-schema-biller-" + UUID.randomUUID(), "Biller"), actor);
        var service = catalog.createService(new ServiceChange(biller.billerId(), "route", "Schema Service",
                Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))), actor);

        var outcomes = race(
                () -> catalog.updateService(service.serviceId(), new ServiceChange(biller.billerId(), "route",
                        "Schema Service", Optional.empty(), Optional.empty(), List.of(new SubscriberField("accountOne", true, 32))), actor),
                () -> catalog.updateService(service.serviceId(), new ServiceChange(biller.billerId(), "route",
                        "Schema Service", Optional.empty(), Optional.empty(), List.of(new SubscriberField("accountTwo", true, 32))), actor));

        assertSingleOptimisticConflict(outcomes);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM service_input_fields WHERE service_id = ?",
                Integer.class, service.serviceId()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE object_reference = ?",
                Integer.class, "service:" + service.serviceId()));
    }

    private ActorContext.Authenticated createAdmin() {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, 'Concurrency Admin', 'ADMIN')",
                id, "+201" + Long.toUnsignedString(id.getLeastSignificantBits()));
        return new ActorContext.Authenticated(new AccountId(id), AccountRole.ADMIN,
                new CorrelationId(UUID.randomUUID()));
    }

    private static List<Throwable> race(Write first, Write second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Throwable> one = executor.submit(() -> run(ready, start, first));
            Future<Throwable> two = executor.submit(() -> run(ready, start, second));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            return java.util.Arrays.asList(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        }
    }

    private static Throwable run(CountDownLatch ready, CountDownLatch start, Write operation) {
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                return new IllegalStateException("Concurrent test start timed out");
            }
            operation.run();
            return null;
        } catch (Throwable failure) {
            return failure;
        }
    }

    private static void assertSingleOptimisticConflict(List<Throwable> outcomes) {
        assertEquals(1, outcomes.stream().filter(failure -> failure == null).count());
        assertEquals(1, outcomes.stream().filter(CatalogConcurrencyIT::isOptimisticConflict).count(), outcomes.toString());
    }

    private static boolean isOptimisticConflict(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao.OptimisticLockingFailureException
                    || cause instanceof jakarta.persistence.OptimisticLockException) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    private interface Write {
        void run();
    }
}
