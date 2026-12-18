package com.paylink.paylink.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackKind;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import com.paylink.paylink.integration.application.CallbackReceiptService;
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

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CallbackReceiptPersistenceIT {
    private static final ProviderCorrelation CORRELATION =
            new ProviderCorrelation("payment-0001");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private CallbackReceiptService receipts;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void recordsEquivalentDuplicateAndRejectsConflictingCallback() {
        var payload = callback("event-1", "tx-1", CallbackKind.CONFIRMED,
                new ProviderEvidence("ev-1"));

        assertEquals(CallbackDisposition.ACCEPTED, receipts.record(payload));
        assertEquals(CallbackDisposition.DUPLICATE, receipts.record(payload));

        var conflict = callback("event-1", "tx-2", CallbackKind.CONFIRMED,
                new ProviderEvidence("ev-2"));
        assertEquals(CallbackDisposition.CONFLICT, receipts.record(conflict));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM biller_callback_receipts", Integer.class));
    }

    @Test
    void concurrentEquivalentCallbackCreatesOneReceipt() throws Exception {
        var payload = callback("event-concurrent", "tx-1", CallbackKind.PENDING, null);
        var barrier = new CountDownLatch(2);
        var dispositions = new CopyOnWriteArrayList<CallbackDisposition>();

        try (var executor = Executors.newFixedThreadPool(2)) {
            executor.submit(() -> {
                barrier.countDown();
                try {
                    barrier.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                dispositions.add(receipts.record(payload));
            });
            executor.submit(() -> {
                barrier.countDown();
                try {
                    barrier.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                dispositions.add(receipts.record(payload));
            });
            executor.shutdown();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }

        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM biller_callback_receipts WHERE event_id = 'event-concurrent'",
                Integer.class));
        assertEquals(1, dispositions.stream()
                .filter(disposition -> disposition == CallbackDisposition.ACCEPTED).count());
        assertEquals(1, dispositions.stream()
                .filter(disposition -> disposition == CallbackDisposition.DUPLICATE).count());
    }

    private static CallbackPayload callback(String eventId, String transactionReference,
            CallbackKind kind, ProviderEvidence evidence) {
        return new CallbackPayload("ElectroCo", CORRELATION, Optional.of("payment-1"),
                Optional.of(eventId), Optional.of(transactionReference), kind,
                kind.name().toLowerCase(), Optional.of(Instant.parse("2026-12-17T12:00:00Z")),
                Optional.ofNullable(evidence));
    }
}
