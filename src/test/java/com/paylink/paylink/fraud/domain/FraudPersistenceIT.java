package com.paylink.paylink.fraud.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Currency;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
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
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class FraudPersistenceIT {
    private static final Instant CURRENT = Instant.parse("2026-12-09T10:15:30.123456Z");
    private static final Instant SIXTY_SECOND_START = CURRENT.minusSeconds(60);
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(5000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private PaymentAttemptRepository attempts;

    @Autowired
    private FraudPort fraud;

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
    void productionFraudPortBeanIsTransactionProxied() {
        assertTrue(AopUtils.isAopProxy(fraud));
    }

    @Test
    void productionServiceRecordsAttemptAndCountsItBeforeCommitExactlyOnce() {
        var payer = payer();
        var paymentId = payment(payer);
        var context = new AttemptContext(new AccountId(payer.accountId()), new PaymentId(paymentId), CURRENT);

        transactions.executeWithoutResult(status -> {
            var snapshot = fraud.recordAttempt(context);
            assertEquals(PaymentAttemptEntity.databaseTime(CURRENT), snapshot.attemptedAt());
            assertEquals(1L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, snapshot.attemptedAt()));
        });
        assertEquals(1L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void sixthQualifyingAttemptIsRejectedAndFirstFiveAreAllowed() {
        var payer = payer();
        transactions.executeWithoutResult(status -> {
            for (int index = 1; index <= 6; index++) {
                var paymentId = payment(payer);
                var attempt = fraud.recordAttempt(new AttemptContext(new AccountId(payer.accountId()),
                        new PaymentId(paymentId), CURRENT));
                var decision = fraud.evaluate(context(payer, attempt, AdmissionBlockStatus.CLEAR,
                        "350.00", "2.50", "0.00"));
                if (index <= 5) {
                    assertEquals(new FraudPort.Approved(), decision);
                } else {
                    assertEquals(new FraudPort.Rejected("VELOCITY_LIMIT_EXCEEDED",
                            java.util.Optional.of(CURRENT.plusSeconds(600))), decision);
                }
            }
        });
    }

    @Test
    void callerRollbackRemovesTheProductionServiceAttempt() {
        var payer = payer();
        var paymentId = payment(payer);
        var context = new AttemptContext(new AccountId(payer.accountId()), new PaymentId(paymentId), CURRENT);

        transactions.executeWithoutResult(status -> {
            var snapshot = fraud.recordAttempt(context);
            entities.flush();
            assertTrue(attempts.findById(snapshot.attemptId()).isPresent());
            status.setRollbackOnly();
        });

        assertEquals(0L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void productionServiceRejectsDuplicatePaymentAttempt() {
        var payer = payer();
        var paymentId = payment(payer);
        var context = new AttemptContext(new AccountId(payer.accountId()), new PaymentId(paymentId), CURRENT);

        rejects("23505", () -> transactions.executeWithoutResult(status -> {
            fraud.recordAttempt(context);
            fraud.recordAttempt(context);
            entities.flush();
        }));
    }

    @Test
    void productionServiceRequiresCallerOwnedTransaction() {
        var payer = payer();
        var paymentId = payment(payer);

        assertThrows(IllegalTransactionStateException.class, () -> fraud.recordAttempt(new AttemptContext(
                new AccountId(payer.accountId()), new PaymentId(paymentId), CURRENT)));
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

        assertEquals(2L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void countsFiveAttemptsInsideTheRollingWindow() {
        var payer = payer();
        insertOffsets(payer, -59, -45, -30, -15, 0);

        assertEquals(5L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void countsSixAttemptsInsideTheRollingWindow() {
        var payer = payer();
        insertOffsets(payer, -59, -48, -36, -24, -12, 0);

        assertEquals(6L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void countsTheSameStoredAttemptsAgainstDifferentSuppliedWindows() {
        var payer = payer();
        insertOffsets(payer, -91, -90, -75, -60, -45, -30, -20, 0);
        insertAttempt(payer, CURRENT.plusNanos(1_000));
        insertAttempt(payer(), CURRENT);

        assertEquals(2L, attempts.countInWindow(payer.accountId(), CURRENT.minusSeconds(30), CURRENT));
        assertEquals(4L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
        assertEquals(6L, attempts.countInWindow(payer.accountId(), CURRENT.minusSeconds(90), CURRENT));
        var fractionalStart = CURRENT.minus(Duration.ofMillis(30_250));
        assertEquals(3L, attempts.countInWindow(payer.accountId(), fractionalStart, CURRENT));
    }

    @Test
    void truncatingASubMicrosecondLowerBoundaryPreservesStoredMembership() {
        var payer = payer();
        var exactStart = CURRENT.minus(Duration.ofSeconds(30, 250_000_250));
        var databaseStart = PaymentAttemptEntity.databaseTime(exactStart);
        var firstIncluded = databaseStart.plusNanos(1_000);
        insertAttempt(payer, databaseStart);
        insertAttempt(payer, firstIncluded);

        assertTrue(databaseStart.isBefore(exactStart));
        assertTrue(firstIncluded.isAfter(exactStart));
        assertEquals(1L, attempts.countInWindow(payer.accountId(), databaseStart, CURRENT));
    }

    @Test
    void excludesTheExactLowerBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(60));

        assertEquals(0L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void includesAnAttemptJustInsideTheLowerBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(60).plusNanos(1_000));

        assertEquals(1L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void includesTheExactUpperBoundary() {
        var payer = payer();
        insertAttempt(payer, CURRENT);

        assertEquals(1L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void excludesFutureAttempts() {
        var payer = payer();
        insertAttempt(payer, CURRENT.plusNanos(1_000));

        assertEquals(0L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void excludesAttemptsOlderThanTheWindow() {
        var payer = payer();
        insertAttempt(payer, CURRENT.minusSeconds(61));

        assertEquals(0L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void excludesAttemptsFromOtherPayers() {
        var requested = payer();
        var other = payer();
        insertAttempt(requested, CURRENT);
        insertAttempt(other, CURRENT);

        assertEquals(1L, attempts.countInWindow(requested.accountId(), SIXTY_SECOND_START, CURRENT));
    }

    @Test
    void countSeesTheCurrentInsertedAttemptInTheCallerTransaction() {
        var payer = payer();
        var attempt = attempt(payer, CURRENT);

        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            assertEquals(1L, attempts.countInWindow(payer.accountId(), SIXTY_SECOND_START, CURRENT));
        });
    }

    @Test
    void fractionalWindowCountSeesTheCurrentAttemptOnceUntilCallerRollback() {
        var payer = payer();
        var supplied = CURRENT.plusNanos(789);
        var current = PaymentAttemptEntity.databaseTime(supplied);
        var start = current.minus(Duration.ofMillis(30_250));
        insertAttempt(payer, start);
        insertAttempt(payer, start.plusNanos(1_000));
        var attempt = attempt(payer, current);

        assertEquals(1L, attempts.countInWindow(payer.accountId(), start, current));
        transactions.executeWithoutResult(status -> {
            attempts.insert(attempt);
            assertEquals(2L, attempts.countInWindow(payer.accountId(), start, current));
            assertEquals(2L, attempts.countInWindow(payer.accountId(), start, current));
            status.setRollbackOnly();
        });
        assertEquals(1L, attempts.countInWindow(payer.accountId(), start, current));
        assertTrue(attempts.findById(attempt.id()).isEmpty());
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
        var current = PaymentAttemptEntity.databaseTime(supplied);
        assertEquals(stored, current);
        assertEquals(1L, attempts.countInWindow(payer.accountId(), current.minusSeconds(60), current));
    }

    @Test
    void hibernateValidatesTheProductionFlywaySchema() {
        assertEquals("validate", environment.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
        assertTrue(entityManagerFactory.unwrap(SessionFactory.class).isOpen());
        assertEquals(PaymentAttemptEntity.class,
                entityManagerFactory.getMetamodel().entity(PaymentAttemptEntity.class).getJavaType());
        var versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19"),
                versions);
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

    private static FraudContext context(Payer payer, AttemptSnapshot attempt, AdmissionBlockStatus blockStatus,
            String principal, String fee, String exposure) {
        var accountId = new AccountId(payer.accountId());
        var account = new AccountSnapshot(new AccountView(accountId, AccountRole.CUSTOMER,
                VerificationLevel.BASIC, java.util.Optional.empty()), blockStatus);
        var egp = Currency.getInstance("EGP");
        var limits = new LimitSnapshot(new Money(new java.math.BigDecimal("5.00"), egp),
                new Money(new java.math.BigDecimal("10000.00"), egp),
                new Money(new java.math.BigDecimal("5000.00"), egp));
        return new FraudContext(account, attempt, new Money(new java.math.BigDecimal(principal), egp),
                new Money(new java.math.BigDecimal(fee), egp), new Money(new java.math.BigDecimal(exposure), egp),
                limits, LocalDate.ofInstant(attempt.attemptedAt(), java.time.ZoneId.of("Africa/Cairo")));
    }

    private record Payer(UUID accountId, UUID walletId, UUID billerId, UUID serviceId, String billerCode) {
    }
}
