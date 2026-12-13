package com.paylink.foundationfixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.fraud.domain.FraudInfrastructureTestConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(
        classes = {PaylinkApplication.class, JpaProbeConfiguration.class, FraudInfrastructureTestConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.flyway.locations=classpath:db/jpa-foundation-test")
class JpaFoundationIT {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private JpaProbeRepository probes;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactions;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void validatesMigratedSchemaAndPersistsAcrossTransactions() {
        assertTrue(entityManagerFactory.unwrap(SessionFactory.class).isOpen());
        assertEquals("migrated", probes.findById(1).orElseThrow().marker());

        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> probes.saveAndFlush(new JpaProbe(2, "persisted")));
        String marker = tx.execute(status -> probes.findById(2).orElseThrow().marker());
        assertEquals("persisted", marker);
    }

    @Test
    void rollsBackFlushedInsert() {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> {
            probes.saveAndFlush(new JpaProbe(3, "rolled back"));
            status.setRollbackOnly();
        });

        assertFalse(probes.existsById(3));
    }

    @Test
    void rejectsSchemaWithoutMappedTable() {
        Exception failure = assertThrows(Exception.class, () -> {
            try (var ignored = new SpringApplicationBuilder(PaylinkApplication.class, JpaProbeConfiguration.class,
                    FraudInfrastructureTestConfiguration.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                            "--spring.datasource.username=" + POSTGRES.getUsername(),
                            "--spring.datasource.password=" + POSTGRES.getPassword(),
                            "--spring.flyway.enabled=false",
                            "--spring.jpa.properties.hibernate.default_schema=missing_jpa_fixture")) {
                // Successful startup would fail the assertion.
            }
        });

        SchemaManagementException schemaFailure = cause(failure, SchemaManagementException.class);
        assertNotNull(schemaFailure);
        assertTrue(schemaFailure.getMessage().contains("foundation_jpa_probe"));
    }

    @Test
    void pessimisticWriteLockBlocksIndependentTransactionUntilRelease() throws InterruptedException {
        TransactionTemplate holder = new TransactionTemplate(transactions);
        ExecutorService contender = Executors.newSingleThreadExecutor();
        try {
            holder.executeWithoutResult(status -> {
                assertTrue(probes.lockById(1).isPresent());
                Future<Boolean> competingLock = contender.submit(this::tryLockWithDatabaseTimeout);
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> competingLock.get(8, TimeUnit.SECONDS));
                SQLException databaseError = cause(failure, SQLException.class);
                assertNotNull(databaseError);
                assertEquals("55P03", databaseError.getSQLState());
            });

            assertTrue(tryLockWithDatabaseTimeout());
        } finally {
            contender.shutdownNow();
            assertTrue(contender.awaitTermination(8, TimeUnit.SECONDS));
        }
    }

    private boolean tryLockWithDatabaseTimeout() {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(status -> {
            // Test-only PostgreSQL controls bound the independent transaction's wait.
            entityManager.createNativeQuery("select set_config('lock_timeout', '900ms', true)")
                    .getSingleResult();
            return probes.lockById(1).isPresent();
        }));
    }

    private static <T extends Throwable> T cause(Throwable failure, Class<T> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
        }
        return null;
    }
}
