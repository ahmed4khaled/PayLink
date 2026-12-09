package com.paylink.paylink.fraud.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FraudPersistenceIT {
    private static final Instant CURRENT = Instant.parse("2026-12-09T10:15:30.123456Z");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(5000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private PaymentAttemptRepository attempts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entities;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private Environment environment;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void caller() {
        transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void insertsAndReloadsAnImmutableAttemptFact() {
        var payer = payer();
        var paymentId = payment(payer);
        var attempt = new PaymentAttemptEntity(UUID.randomUUID(), paymentId, payer.accountId(), CURRENT);

        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            flushAndClear();
            var found = attempts.findById(attempt.id()).orElseThrow();
            assertEquals(attempt.id(), found.id());
            assertEquals(paymentId, found.paymentId());
            assertEquals(payer.accountId(), found.payerAccountId());
            assertEquals(CURRENT, found.attemptedAt());
        });
    }

    @Test
    void storesMultipleDistinctAttemptsForOnePayer() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(20));
        insertAttempt(payer, CURRENT);

        assertEquals(2L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void countsFiveAttemptsInsideTheRollingWindow() {
        var payer = payer();
        insertOffsets(payer, -59, -45, -30, -15, 0);

        assertEquals(5L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void countsSixAttemptsInsideTheRollingWindow() {
        var payer = payer();
        insertOffsets(payer, -59, -48, -36, -24, -12, 0);

        assertEquals(6L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void excludesTheExactLowerBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(60));

        assertEquals(0L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void includesAnAttemptJustInsideTheLowerBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(60).plusNanos(1_000));

        assertEquals(1L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void includesTheExactUpperBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT);

        assertEquals(1L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void excludesFutureAttempts() {
        var payer = payer();
        insertAttempt(payer, CURRENT.plusNanos(1_000));

        assertEquals(0L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void excludesAttemptsOlderThanTheWindow() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(61));

        assertEquals(0L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
    }

    @Test
    void excludesAttemptsFromOtherPayers() {
        var requested = payer();
        var other = payer();
        insertAttempt(requested, CURRENT);
        insertAttempt(other, CURRENT);

        assertEquals(1L, attempts.countQualifyingAttempts(requested.accountId(), CURRENT));
    }

    @Test
    void countSeesTheCurrentInsertedAttemptInTheCallerTransaction() {
        var payer = payer();
        var attempt = attempt(payer, CURRENT);

        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            assertEquals(1L, attempts.countQualifyingAttempts(payer.accountId(), CURRENT));
        });
    }

    @Test
    void databaseRejectsASecondAttemptForTheSamePayment() {
        var payer = payer();
        var paymentId = payment(payer);
        insert(new PaymentAttemptEntity(UUID.randomUUID(), paymentId, payer.accountId(), CURRENT));

        rejects("23505", () -> transactions.executeWithoutResult(status -> {
            attempts.insert(new PaymentAttemptEntity(UUID.randomUUID(), paymentId, payer.accountId(), CURRENT));
            entities.flush();
        }));
    }

    @Test
    void databaseRejectsMissingPaymentsAndMismatchedPaymentOwners() {
        var payer = payer();
        rejects("23503", () -> transactions.executeWithoutResult(status -> {
            attempts.insert(new PaymentAttemptEntity(UUID.randomUUID(), UUID.randomUUID(), payer.accountId(),
                    CURRENT));
            entities.flush();
        }));

        var owner = payer();
        var other = payer();
        var paymentId = payment(owner);
        rejects("23503", () -> transactions.executeWithoutResult(status -> {
            attempts.insert(new PaymentAttemptEntity(UUID.randomUUID(), paymentId, other.accountId(), CURRENT));
            entities.flush();
        }));
    }

    @Test
    void callerRollbackRemovesTheInsertedAttempt() {
        var payer = payer();
        var attempt = attempt(payer, CURRENT);

        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            entities.flush();
            assertTrue(attempts.findById(attempt.id()).isPresent());
            status.setRollbackOnly();
        });

        assertTrue(attempts.findById(attempt.id()).isEmpty());
    }

    @Test
    void insertRequiresAnExistingCallerTransaction() {
        var payer = payer();
        var attempt = attempt(payer, CURRENT);

        assertThrows(IllegalTransactionStateException.class, () -> attempts.insert(attempt));
        assertTrue(attempts.findById(attempt.id()).isEmpty());
    }

    @Test
    void normalizesStoredFactsAndWindowBoundariesToPostgresMicroseconds() {
        var payer = payer();
        var supplied = Instant.parse("2026-12-09T10:15:30.123456789Z");
        var stored = Instant.parse("2026-12-09T10:15:30.123456Z");
        var attempt = attempt(payer, supplied);
        insert(attempt);

        assertEquals(stored, attempts.findById(attempt.id()).orElseThrow().attemptedAt());
        assertEquals(1L, attempts.countQualifyingAttempts(payer.accountId(), supplied));
    }

    @Test
    void hibernateValidatesTheProductionFlywaySchema() {
        assertEquals("validate", environment.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
        assertTrue(entityManagerFactory.unwrap(SessionFactory.class).isOpen());
        assertEquals(PaymentAttemptEntity.class,
                entityManagerFactory.getMetamodel().entity(PaymentAttemptEntity.class).getJavaType());
        assertEquals(List.of("1", "2", "3", "4", "5", "6"), jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class));
    }

    private void insertOffsets(Payer payer, long... offsets) {
        for (long offset : offsets) {
            insertAttempt(payer, CURRENT.plusSeconds(offset));
        }
    }

    private void insertAttempt(Payer payer, Instant attemptedAt) {
        insert(attempt(payer, attemptedAt));
    }

    private PaymentAttemptEntity attempt(Payer payer, Instant attemptedAt) {
        return new PaymentAttemptEntity(UUID.randomUUID(), payment(payer), payer.accountId(), attemptedAt);
    }

    private void insert(PaymentAttemptEntity attempt) {
        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            entities.flush();
        });
    }

    private void flushAndClear() {
        entities.flush();
        entities.clear();
    }

    private Payer payer() {
        var accountId = UUID.randomUUID();
        var walletId = UUID.randomUUID();
        var billerId = UUID.randomUUID();
        var serviceId = UUID.randomUUID();
        var billerCode = "fraud-biller-" + billerId;
        jdbc.update("""
                INSERT INTO accounts (account_id, normalized_phone, full_name, role)
                VALUES (?, ?, 'Fraud Persistence Fixture', 'CUSTOMER')
                """, accountId, "+201005" + PHONE_SUFFIX.incrementAndGet());
        jdbc.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", walletId, accountId);
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'Fraud Biller')",
                billerId, billerCode);
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name)
                VALUES (?, ?, 'FRAUD_SERVICE', 'Fraud Service')
                """, serviceId, billerId);
        return new Payer(accountId, walletId, billerId, serviceId, billerCode);
    }

    private UUID payment(Payer payer) {
        var quoteId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var created = OffsetDateTime.ofInstant(CURRENT.minusSeconds(120), ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code,
                    provider_service_code, subscriber_fields, principal, fee, total, currency,
                    pricing_business_date, pricing_evidence_ref, inquiry_evidence_ref, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, 'FRAUD_SERVICE', '{"account":"fixture"}'::jsonb,
                    10.00, 2.50, 12.50, 'EGP',
                    ?, 'pricing-evidence', 'inquiry-evidence', ?, ?)
                """, quoteId, payer.accountId(), payer.serviceId(), payer.billerId(), payer.billerCode(),
                LocalDate.of(2026, 12, 9), created, created.plusMinutes(5));
        jdbc.update("""
                INSERT INTO payments (payment_id, public_reference, payer_account_id, payer_wallet_id, quote_id,
                    biller_id, idempotency_key, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, paymentId, "PAY-" + paymentId, payer.accountId(), payer.walletId(), quoteId,
                payer.billerId(), "fraud-key-" + paymentId, created);
        return paymentId;
    }

    private static void rejects(String state, Runnable write) {
        var failure = assertThrows(RuntimeException.class, write::run);
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException databaseError) {
                assertEquals(state, databaseError.getSQLState());
                return;
            }
        }
        fail("Expected PostgreSQL SQLSTATE " + state, failure);
    }

    private record Payer(UUID accountId, UUID walletId, UUID billerId, UUID serviceId, String billerCode) {
    }
}
