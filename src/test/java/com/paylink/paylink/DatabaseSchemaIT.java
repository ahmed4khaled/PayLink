package com.paylink.paylink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class DatabaseSchemaIT {
    private static final String SCHEMA = "schema_test";
    private static final List<String> VERSIONS = List.of(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(1000);
    private static final Set<String> TABLES = Set.of(
            "accounts", "account_credentials", "login_sessions", "login_failures", "account_blocks",
            "account_verification_events",
            "wallets", "ledger_accounts", "financial_movements", "ledger_entries", "top_ups",
            "audit_log_entries", "billers", "biller_services", "service_input_fields",
            "fee_rules", "fee_tiers", "promotions", "payment_quotes", "payments",
            "payment_status_history", "status_inquiry_attempts", "payment_attempts", "commission_awards",
            "payment_limit_configuration",
            "payment_notification_outcomes", "notification_deliveries", "notification_delivery_attempts",
            "biller_callback_receipts", "settlement_files", "settlement_records", "settlement_file_conflicts",
            "reconciliation_runs", "reconciliation_results", "reconciliation_run_conflicts",
            "work_outbox", "reconciliation_requests");
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @BeforeAll
    static void migrateFreshDatabase() {
        assertEquals(VERSIONS.size(), flyway(SCHEMA, "latest").migrate().migrationsExecuted);
    }

    @Test
    void freshDatabaseContainsExactlyTheProductionTablesAndVersions() {
        var db = jdbc(SCHEMA);
        assertCompatibleVersions(appliedVersions(db));
        assertEquals(TABLES, Set.copyOf(db.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, String.class)));
    }

    @Test
    void validatesChecksumsAndRestartsThroughTheDefaultProductionLocation() {
        var original = jdbc(SCHEMA);
        var payer = payer(original);
        flyway(SCHEMA, "latest").validate();
        for (int restart = 0; restart < 2; restart++) {
            try (var app = new SpringApplicationBuilder(PaylinkApplication.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + jdbcUrl(SCHEMA),
                            "--spring.datasource.username=" + POSTGRES.getUsername(),
                            "--spring.datasource.password=" + POSTGRES.getPassword(),
                            "--spring.flyway.schemas=" + SCHEMA)) {
                var db = app.getBean(JdbcTemplate.class);
                assertCompatibleVersions(appliedVersions(db));
                assertEquals("CUSTOMER", db.queryForObject(
                        "SELECT role FROM accounts WHERE account_id = ?", String.class, payer.accountId()));
            }
        }
        assertEquals(0, flyway(SCHEMA, "latest").migrate().migrationsExecuted);
    }

    @Test
    void upgradesCurrentDevelopWithoutLosingExistingPayer() {
        var schema = "develop_upgrade";
        assertEquals(11, flyway(schema, "11").migrate().migrationsExecuted);
        var db = jdbc(schema);
        var existing = payer(db);
        var integrated = flyway(schema, "latest");
        assertEquals(VERSIONS.size() - 11, integrated.migrate().migrationsExecuted);
        integrated.validate();
        assertCompatibleVersions(appliedVersions(db));
        assertEquals("CUSTOMER", db.queryForObject("SELECT role FROM accounts WHERE account_id = ?",
                String.class, existing.accountId()));
        assertEquals(0, integrated.migrate().migrationsExecuted);
    }

    @Test
    void upgradesFromV4V5AndV6WithExistingRows() {
        var upgradeSchema = "upgrade_test";
        assertEquals(4, flyway(upgradeSchema, "4").migrate().migrationsExecuted);
        var db = jdbc(upgradeSchema);
        assertEquals(VERSIONS.subList(0, 4), appliedVersions(db));
        var payer = payer(db);
        var catalog = catalog(db);
        var funding = topUp(db, payer.walletId(), null, "CARD_TOP_UP", "card-upgrade", null);
        movement(db, payer, "CARD_TOP_UP", null, null, funding, "card-post-upgrade");

        assertEquals(1, flyway(upgradeSchema, "5").migrate().migrationsExecuted);
        var payment = payment(db, payer, catalog, "upgrade-key");
        var hold = movement(db, payer, "HOLD", payment, null, null, "upgrade-hold");
        movement(db, payer, "CAPTURE", payment, hold, null, "upgrade-capture");
        var legacyBlock = UUID.randomUUID();
        db.update("INSERT INTO account_blocks (block_id, account_id, kind, reason_code) VALUES (?, ?, 'MANUAL', 'legacy')",
                legacyBlock, payer.accountId());

        var latest = flyway(upgradeSchema, "latest");
        assertEquals(VERSIONS.size() - 5, latest.migrate().migrationsExecuted);
        latest.validate();
        assertCompatibleVersions(appliedVersions(db));
        assertEquals(3, db.queryForObject("SELECT count(*) FROM financial_movements", Integer.class));
        assertEquals(3, db.queryForObject("SELECT count(*) FROM financial_movements WHERE finalized", Integer.class));
        assertEquals("INITIATED", db.queryForObject(
                "SELECT status FROM payments WHERE payment_id = ?", String.class, payment));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM account_blocks", Integer.class));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM account_blocks WHERE created_at IS NOT NULL",
                Integer.class));
        rejects("23505", () -> movement(db, payer, "RELEASE", payment, hold, null, "upgrade-release"));
    }

    @Test
    void enforcesAccountIdentityAndSessionDigests() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var phone = db.queryForObject("SELECT normalized_phone FROM accounts WHERE account_id = ?",
                String.class, payer.accountId());
        rejects("23505", () -> db.update("""
                INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, 'Duplicate', 'AGENT')
                """, UUID.randomUUID(), phone));
        rejects("23514", () -> db.update("""
                INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, 'Invalid', 'OWNER')
                """, UUID.randomUUID(), nextPhone()));
        db.update("INSERT INTO account_credentials (account_id, password_hash) VALUES (?, 'hash-fixture')",
                payer.accountId());
        String sessionSql = """
                INSERT INTO login_sessions (session_id, account_id, token_digest, expires_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP + INTERVAL '1 hour')
                """;
        byte[] digest = {3, 7, 9};
        db.update(sessionSql, UUID.randomUUID(), payer.accountId(), digest);
        rejects("23505", () -> db.update(sessionSql, UUID.randomUUID(), payer.accountId(), digest));
        rejects("23514", () -> db.update(sessionSql, UUID.randomUUID(), payer.accountId(), new byte[0]));
    }

    @Test
    void enforcesPayerScopedKeyAndOptionalVersionedFingerprint() {
        var db = jdbc(SCHEMA);
        var first = payer(db);
        var other = payer(db);
        var catalog = catalog(db);
        var payment = payment(db, first, catalog, "shared-key");
        rejects("23505", () -> payment(db, first, catalog, "shared-key"));
        payment(db, other, catalog, "shared-key");
        assertEquals(2, db.queryForObject("""
                SELECT count(*) FROM payments WHERE idempotency_key = 'shared-key'
                    AND payer_account_id IN (?, ?)
                """, Integer.class, first.accountId(), other.accountId()));
        assertNull(db.queryForObject("SELECT request_fingerprint FROM payments WHERE payment_id = ?",
                byte[].class, payment));
        rejects("23514", () -> db.update("UPDATE payments SET fingerprint_version = 1 WHERE payment_id = ?", payment));
        db.update("UPDATE payments SET fingerprint_version = 1, request_fingerprint = ? WHERE payment_id = ?",
                new byte[] {1}, payment);
    }

    @Test
    void rejectsBrokenAndMismatchedForeignKeys() {
        var db = jdbc(SCHEMA);
        var first = payer(db);
        var other = payer(db);
        var catalog = catalog(db);
        var otherCatalog = catalog(db);
        var approvedQuote = quote(db, first, catalog, "350.00", "2.50", "352.50");
        rejects("23503", () -> insertPayment(db, first, catalog, UUID.randomUUID(), "unknown-quote", "INITIATED"));
        rejects("23503", () -> insertPayment(db, other, catalog, approvedQuote, "other-quote", "INITIATED"));
        rejects("23503", () -> insertPayment(db, first, otherCatalog, approvedQuote, "other-biller", "INITIATED"));
        rejects("23503", () -> insertPayment(db, new Payer(first.accountId(), other.walletId()),
                catalog, approvedQuote, "wrong-wallet", "INITIATED"));
        var payment = insertPayment(db, first, catalog, approvedQuote, "valid", "INITIATED");
        rejects("23503", () -> db.update("""
                INSERT INTO payment_attempts (attempt_id, payment_id, payer_account_id, attempted_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP)
                """, UUID.randomUUID(), payment, other.accountId()));
        rejects("23503", () -> movement(db, other, "HOLD", payment, null, null, "bad-wallet"));
    }

    @Test
    void checksExactMoneyAndQuoteTotals() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var catalog = catalog(db);
        rejects("23514", () -> quote(db, payer, catalog, "-1.00", "2.50", "1.50"));
        rejects("23514", () -> quote(db, payer, catalog, "350.00", "-2.50", "347.50"));
        rejects("23514", () -> quote(db, payer, catalog, "350.00", "2.50", "352.49"));
        rejects("23514", () -> quote(db, payer, catalog, "NaN", "2.50", "NaN"));
        rejects("22003", () -> quote(db, payer, catalog, "10000000000000000.00", "0", "10000000000000000.00"));
        var quote = quote(db, payer, catalog, "350.00", "2.50", "352.50");
        assertEquals(new BigDecimal("352.50"), db.queryForObject(
                "SELECT total FROM payment_quotes WHERE quote_id = ?", BigDecimal.class, quote));
    }

    @Test
    void admitsOnlyKnownStatesAndKeepsFailureSeparateFromRefund() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var catalog = catalog(db);
        var quote = quote(db, payer, catalog, "350.00", "2.50", "352.50");
        rejects("23514", () -> insertPayment(db, payer, catalog, quote, "invalid-state", "CANCELLED"));
        var payment = insertPayment(db, payer, catalog, quote, "lifecycle", "INITIATED");
        String insertHistory = """
                INSERT INTO payment_status_history (payment_id, sequence_no, from_status, to_status,
                    reason_code, occurred_at) VALUES (?, ?, ?, ?, 'test', CURRENT_TIMESTAMP)
                """;
        db.update(insertHistory, payment, 1, null, "INITIATED");
        rejects("23514", () -> db.update(insertHistory, payment, 2, "INITIATED", "INVALID"));
        db.update(insertHistory, payment, 2, "INITIATED", "FUNDS_HELD");
        db.update(insertHistory, payment, 3, "FUNDS_HELD", "SENT_TO_BILLER");
        db.update(insertHistory, payment, 4, "SENT_TO_BILLER", "FAILED");
        db.update(insertHistory, payment, 5, "FAILED", "REFUNDED");
        assertEquals(List.of("INITIATED", "FUNDS_HELD", "SENT_TO_BILLER", "FAILED", "REFUNDED"),
                db.queryForList("SELECT to_status FROM payment_status_history "
                                + "WHERE payment_id = ? ORDER BY sequence_no",
                        String.class, payment));
        rejects("23514", () -> db.update("UPDATE payments SET receipt_reference = 'bad' WHERE payment_id = ?",
                payment));
    }

    @Test
    void recordsOneFraudAttemptAndRequiresEvidenceForDefinitiveInquiryOutcomes() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var payment = payment(db, payer, catalog(db), "inquiry");
        String attempt = """
                INSERT INTO payment_attempts (attempt_id, payment_id, payer_account_id, attempted_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP)
                """;
        db.update(attempt, UUID.randomUUID(), payment, payer.accountId());
        rejects("23505", () -> db.update(attempt, UUID.randomUUID(), payment, payer.accountId()));
        db.update("""
                INSERT INTO status_inquiry_attempts (payment_id, attempt_no, due_at)
                VALUES (?, 1, CURRENT_TIMESTAMP)
                """, payment);
        String finish = """
                UPDATE status_inquiry_attempts
                SET started_at = CURRENT_TIMESTAMP, finished_at = CURRENT_TIMESTAMP,
                    outcome = 'CONFIRMED', reason_code = 'PAID', evidence_ref = ?
                WHERE payment_id = ? AND attempt_no = 1
                """;
        rejects("23514", () -> db.update(finish, null, payment));
        assertEquals(1, db.update(finish, "provider-confirmation", payment));
    }

    @Test
    void supportsFundingReferencesAndLedgerDerivedAmounts() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var agent = payer(db);
        String reference = "card-" + UUID.randomUUID();
        var funding = topUp(db, payer.walletId(), null, "CARD_TOP_UP", reference, null);
        rejects("23505", () -> topUp(db, agent.walletId(), null, "CARD_TOP_UP", reference, null));
        rejects("23514", () -> topUp(db, payer.walletId(), payer.walletId(), "CASH_TOP_UP", null, "cash"));
        topUp(db, payer.walletId(), agent.walletId(), "CASH_TOP_UP", null, "cash");
        rejects("23505", () -> topUp(db, payer.walletId(), agent.walletId(), "CASH_TOP_UP", null, "cash"));
        movement(db, payer, "CARD_TOP_UP", null, null, funding, "card-" + funding);
        var available = bucket(db, payer.walletId(), "AVAILABLE", null);
        var invalidFunding = topUp(db, payer.walletId(), null, "CARD_TOP_UP", "invalid-" + reference, null);
        for (String invalid : List.of("0", "NaN")) {
            rejects("23514", () -> inTransaction(db, () -> {
                var open = UUID.randomUUID();
                insertMovement(db, open, payer, "CARD_TOP_UP", null, null, invalidFunding, "invalid-" + reference);
                insertEntry(db, open, 1, available, invalid);
            }));
        }
        assertEquals(new BigDecimal("352.50"), db.queryForObject(
                "SELECT sum(signed_amount) FROM ledger_entries WHERE ledger_account_id = ?",
                BigDecimal.class, available));
    }

    @Test
    void enforcesStableOperationKeysAcrossDifferentPayments() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var catalog = catalog(db);
        var first = payment(db, payer, catalog, "first");
        var second = payment(db, payer, catalog, "second");
        movement(db, payer, "HOLD", first, null, null, "stable-hold");
        rejects("23505", () -> movement(db, payer, "HOLD", second, null, null, "stable-hold"));
        rejects("23505", () -> movement(db, payer, "HOLD", first, null, null, "new-hold-key"));
    }

    @Test
    void enforcesHoldOwnershipAndCaptureReleaseExclusionInBothOrders() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var catalog = catalog(db);
        var first = payment(db, payer, catalog, "captured");
        var second = payment(db, payer, catalog, "released");
        var hold = movement(db, payer, "HOLD", first, null, null, "hold-capture");
        var otherHold = movement(db, payer, "HOLD", second, null, null, "hold-release");
        rejects("23503", () -> movement(db, payer, "CAPTURE", first, otherHold, null, "wrong-hold"));
        var capture = movement(db, payer, "CAPTURE", first, hold, null, "capture-first");
        rejects("23503", () -> movement(db, payer, "CAPTURE", second, capture, null, "not-a-hold"));
        rejects("23505", () -> movement(db, payer, "RELEASE", first, hold, null, "release-first"));
        movement(db, payer, "RELEASE", second, otherHold, null, "release-second");
        rejects("23505", () -> movement(db, payer, "CAPTURE", second, otherHold, null, "capture-second"));
    }

    @Test
    void allowsOnlyOneCommissionMovementAndAwardForAPayment() {
        var db = jdbc(SCHEMA);
        var payer = payer(db, "AGENT");
        var catalog = catalog(db);
        var payment = payment(db, payer, catalog, "commission");
        var hold = movement(db, payer, "HOLD", payment, null, null, "hold-before-commission");
        movement(db, payer, "CAPTURE", payment, hold, null, "capture-before-commission");
        db.update("UPDATE payments SET status = 'COMPLETED' WHERE payment_id = ?", payment);
        var commission = movement(db, payer, "COMMISSION", payment, null, null, "award-posting");
        var awardSql = """
                INSERT INTO commission_awards (payment_id, agent_wallet_id, movement_id, amount) VALUES (?, ?, ?, 1)
                """;
        rejects("23503", () -> db.update(awardSql, payment, payer.walletId(), hold));
        db.update(awardSql, payment, payer.walletId(), commission);
        rejects("23505", () -> db.update(awardSql, payment, payer.walletId(), commission));
        rejects("23505", () -> movement(db, payer, "COMMISSION", payment, null, null, "second-award-posting"));
        rejects("55000", () -> db.update("DELETE FROM commission_awards WHERE payment_id = ?", payment));
    }

    @Test
    void preventsMutationOfPostedLedgerQuoteHistoryAndAuditRows() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var catalog = catalog(db);
        var quote = quote(db, payer, catalog, "350.00", "2.50", "352.50");
        var payment = insertPayment(db, payer, catalog, quote, "immutable", "INITIATED");
        var hold = movement(db, payer, "HOLD", payment, null, null, "immutable-hold");
        var available = bucket(db, payer.walletId(), "AVAILABLE", null);
        db.update("""
                INSERT INTO payment_status_history (payment_id, sequence_no, to_status, reason_code, occurred_at)
                VALUES (?, 1, 'INITIATED', 'test', CURRENT_TIMESTAMP)
                """, payment);
        var fact = UUID.randomUUID();
        String auditSql = """
                INSERT INTO audit_log_entries (fact_id, actor_type, actor_account_id, actor_component,
                    action, reason_code, source_module, object_reference, occurred_at, correlation_id, movement_id)
                VALUES (?, ?, ?, ?, 'HOLD', 'ADMISSION', 'WALLET', ?, CURRENT_TIMESTAMP, ?, ?)
                """;
        db.update(auditSql, fact, "AUTHENTICATED", payer.accountId(), null,
                payment.toString(), UUID.randomUUID(), hold);
        db.update(auditSql, UUID.randomUUID(), "SYSTEM", null, "worker", payment.toString(), UUID.randomUUID(), null);
        rejects("23514", () -> db.update(auditSql, UUID.randomUUID(), "SYSTEM", payer.accountId(), "worker",
                payment.toString(), UUID.randomUUID(), null));
        rejects("55000", () -> db.update("UPDATE ledger_accounts SET kind = 'HELD' WHERE ledger_account_id = ?",
                available));
        rejects("55000", () -> db.update(
                "UPDATE financial_movements SET operation_key = 'edited' WHERE movement_id = ?", hold));
        rejects("55000", () -> db.update("DELETE FROM ledger_entries WHERE movement_id = ?", hold));
        rejects("55000", () -> db.execute("TRUNCATE ledger_entries"));
        rejects("55000", () -> db.update("UPDATE payment_quotes SET total = 0 WHERE quote_id = ?", quote));
        var replacement = quote(db, payer, catalog, "400.00", "2.50", "402.50");
        rejects("55000", () -> db.update("UPDATE payments SET quote_id = ? WHERE payment_id = ?",
                replacement, payment));
        rejects("55000", () -> db.update("UPDATE payments SET idempotency_key = 'edited' WHERE payment_id = ?",
                payment));
        rejects("55000", () -> db.update("DELETE FROM payment_status_history WHERE payment_id = ?", payment));
        rejects("55000", () -> db.update("UPDATE audit_log_entries SET reason_code = 'EDITED' WHERE fact_id = ?",
                fact));
    }

    @Test
    void acceptsFeeStrategiesAndRejectsAmbiguousBaseRulesAndDuplicateTiers() {
        var db = jdbc(SCHEMA);
        var catalog = catalog(db);
        var fixed = feeRule(db, catalog.serviceId(), "FIXED", "2.50", null, null);
        rejects("23505", () -> feeRule(db, catalog.serviceId(), "FIXED", "3.00", null, null));
        rejects("23514", () -> feeRule(db, catalog(db).serviceId(), "FIXED", "3.00", "0.015", null));
        feeRule(db, catalog(db).serviceId(), "PERCENTAGE", null, "0.015", "1.00");
        var tiered = feeRule(db, catalog(db).serviceId(), "TIERED", null, null, null);
        String tier = "INSERT INTO fee_tiers (fee_tier_id, fee_rule_id, upper_bound, fee) VALUES (?, ?, ?, ?)";
        db.update(tier, UUID.randomUUID(), tiered, 200, 2);
        db.update(tier, UUID.randomUUID(), tiered, null, 4);
        rejects("23505", () -> db.update(tier, UUID.randomUUID(), tiered, null, 5));
        rejects("23503", () -> db.update(tier, UUID.randomUUID(), fixed, 200, 2));
        db.update("""
                INSERT INTO promotions (promotion_id, biller_id, starts_on, ends_on)
                VALUES (?, ?, DATE '2026-12-06', DATE '2026-12-07')
                """, UUID.randomUUID(), catalog.billerId());
    }

    @Test
    void commitsBalancedFinalizedMovementsInMultiRowStatements() throws SQLException {
        var db = jdbc(SCHEMA);
        var fixture = holdFixture(db);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var otherPayment = payment(db, fixture.payer(), catalog(db), "second-batch-hold");
        try (var connection = Objects.requireNonNull(db.getDataSource()).getConnection()) {
            connection.setAutoCommit(false);
            var tx = transactionJdbc(connection);
            assertEquals(2, tx.update("""
                    INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, payment_id,
                        biller_code, principal_amount, fee_amount)
                    SELECT ?, ?, ?, 'HOLD', ?, quote.biller_code, quote.principal, quote.fee
                    FROM payments payment JOIN payment_quotes quote ON quote.quote_id = payment.quote_id
                    WHERE payment.payment_id = ?
                    UNION ALL
                    SELECT ?, ?, ?, 'HOLD', ?, quote.biller_code, quote.principal, quote.fee
                    FROM payments payment JOIN payment_quotes quote ON quote.quote_id = payment.quote_id
                    WHERE payment.payment_id = ?
                    """, first, first.toString(), fixture.payer().walletId(), fixture.payment(), fixture.payment(),
                    second, second.toString(), fixture.payer().walletId(), otherPayment, otherPayment));
            assertEquals(2, tx.queryForObject("""
                    SELECT count(*) FROM financial_movements WHERE movement_id IN (?, ?) AND NOT finalized
                    """, Integer.class, first, second));
            assertEquals(4, tx.update("""
                    INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount)
                    VALUES (?, 1, ?, -352.50), (?, 2, ?, 352.50), (?, 1, ?, -352.50), (?, 2, ?, 352.50)
                    """, first, fixture.available(), first, fixture.held(),
                    second, fixture.available(), second, fixture.held()));
            assertEquals(2, tx.update("UPDATE financial_movements SET finalized = true WHERE movement_id IN (?, ?)",
                    first, second));
            connection.commit();
        }
        assertFinalizedHold(db, first);
        assertFinalizedHold(db, second);
    }

    @Test
    void rejectsInvalidMovementSetsAtCommitAndRollsBackTheirRows() throws SQLException {
        var db = jdbc(SCHEMA);
        var fixture = holdFixture(db);
        rejectsMovementCommit(db, fixture, List.of(), true, "at least two ledger entries");
        rejectsMovementCommit(db, fixture, List.of("-352.50", "352.50"), false, "must be finalized before commit");
        rejectsMovementCommit(db, fixture, List.of("-352.50", "352.49"), true, "must sum to zero");
        rejectsMovementCommit(db, fixture, List.of("352.50"), true, "at least two ledger entries");
    }

    @Test
    void rejectsDirectFinalizedInsertAndMaterialEditsDuringFinalization() {
        var db = jdbc(SCHEMA);
        var fixture = holdFixture(db);
        var id = UUID.randomUUID();
        rejects("55000", () -> db.update("""
                INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, payment_id,
                    biller_code, principal_amount, fee_amount, finalized)
                VALUES (?, ?, ?, 'HOLD', ?, 'test-biller', 352.50, 0.00, true)
                """, id, id.toString(), fixture.payer().walletId(), fixture.payment()));
        rejects("55000", () -> inTransaction(db, () -> {
            insertMovement(db, id, fixture.payer(), "HOLD", fixture.payment(), null, null, id.toString());
            insertEntry(db, id, 1, fixture.available(), "-352.50");
            insertEntry(db, id, 2, fixture.held(), "352.50");
            db.update("UPDATE financial_movements SET finalized = true, operation_key = ? WHERE movement_id = ?",
                    "changed-" + id, id);
        }));
        assertNoMovementOrEntries(db, id);
    }

    @Test
    void rejectsLateEntriesBalancedPairsAndReopening() {
        var db = jdbc(SCHEMA);
        var fixture = holdFixture(db);
        var hold = movement(db, fixture.payer(), "HOLD", fixture.payment(), null, null, UUID.randomUUID().toString());
        rejects("55000", () -> insertEntry(db, hold, 3, fixture.held(), "1.00"));
        rejects("55000", () -> db.update("""
                INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount)
                VALUES (?, 3, ?, -1.00), (?, 4, ?, 1.00)
                """, hold, fixture.available(), hold, fixture.held()));
        rejects("55000", () -> db.update("UPDATE financial_movements SET finalized = false WHERE movement_id = ?",
                hold));
        rejects("55000", () -> db.update("DELETE FROM financial_movements WHERE movement_id = ?", hold));
        rejects("55000", () -> db.execute("TRUNCATE financial_movements CASCADE"));
        rejects("55000", () -> db.update("UPDATE ledger_entries SET signed_amount = 1 WHERE movement_id = ?", hold));
        assertFinalizedHold(db, hold);
    }

    @Test
    @Timeout(15)
    void blocksOtherConnectionsFromAppendingWhilePostingAndAfterFinalization() throws SQLException {
        var db = jdbc(SCHEMA);
        var fixture = holdFixture(db);
        var id = UUID.randomUUID();
        var source = Objects.requireNonNull(db.getDataSource());
        try (var writer = source.getConnection(); var other = source.getConnection()) {
            writer.setAutoCommit(false);
            other.setAutoCommit(false);
            var posting = transactionJdbc(writer);
            var contender = transactionJdbc(other);
            boundedWaits(posting);
            boundedWaits(contender);
            assertNotEquals(posting.queryForObject("SELECT pg_backend_pid()", Integer.class),
                    contender.queryForObject("SELECT pg_backend_pid()", Integer.class));
            insertMovement(posting, id, fixture.payer(), "HOLD", fixture.payment(), null, null, id.toString());
            insertEntry(posting, id, 1, fixture.available(), "-352.50");
            insertEntry(posting, id, 2, fixture.held(), "352.50");
            finalizeMovement(posting, id);
            // The change is staged but uncommitted. The other backend cannot see or lock this parent yet.
            rejects("23503", () -> insertEntry(contender, id, 3, fixture.held(), "1.00"));
            other.rollback();
            writer.commit();

            // Hold the same row lock used by finalization, now on the visible parent.
            boundedWaits(posting);
            posting.queryForObject("""
                    SELECT finalized FROM financial_movements WHERE movement_id = ? FOR NO KEY UPDATE
                    """, Boolean.class, id);
            boundedWaits(contender);
            rejects("55P03", () -> insertEntry(contender, id, 3, fixture.held(), "1.00"));
            other.rollback();
            writer.rollback();

            boundedWaits(contender);
            rejects("55000", () -> insertEntry(contender, id, 3, fixture.held(), "1.00"));
            other.rollback();
        }
        assertFinalizedHold(db, id);
    }

    @Test
    void preservesAllWalletIdentityFields() {
        var db = jdbc(SCHEMA);
        var payer = payer(db);
        var wallet = payer.walletId();
        var newOwner = account(db, "CUSTOMER");
        rejects("55000", () -> db.update("UPDATE wallets SET account_id = ? WHERE wallet_id = ?", newOwner, wallet));
        rejects("55000", () -> db.update("UPDATE wallets SET wallet_id = ? WHERE wallet_id = ?",
                UUID.randomUUID(), wallet));
        rejects("55000", () -> db.update("UPDATE wallets SET currency = 'USD' WHERE wallet_id = ?", wallet));
        rejects("55000", () -> db.update(
                "UPDATE wallets SET created_at = created_at + interval '1s' WHERE wallet_id = ?", wallet));
        assertEquals(payer.accountId(), db.queryForObject("SELECT account_id FROM wallets WHERE wallet_id = ?",
                UUID.class, wallet));
    }

    @Test
    void preservesFundingMaterialAndHistoryWhileAllowingStatusChanges() {
        var db = jdbc(SCHEMA);
        var target = payer(db).walletId();
        var agent = payer(db, "AGENT").walletId();
        var replacement = payer(db, "AGENT").walletId();
        var cash = topUp(db, target, agent, "CASH_TOP_UP", null, UUID.randomUUID().toString());
        var card = topUp(db, target, null, "CARD_TOP_UP", UUID.randomUUID().toString(), null, "PENDING");
        rejects("55000", () -> db.update("UPDATE top_ups SET amount = 1 WHERE top_up_id = ?", cash));
        rejects("55000", () -> db.update("UPDATE top_ups SET source_agent_wallet_id = ? WHERE top_up_id = ?",
                replacement, cash));
        rejects("55000", () -> db.update("UPDATE top_ups SET source_agent_wallet_id = NULL WHERE top_up_id = ?", cash));
        rejects("55000", () -> db.update("UPDATE top_ups SET destination_wallet_id = ? WHERE top_up_id = ?",
                replacement, card));
        rejects("55000", () -> db.update("UPDATE top_ups SET merchant_reference = 'new-card' WHERE top_up_id = ?",
                card));
        rejects("55000", () -> db.update("UPDATE top_ups SET transfer_key = 'new-cash' WHERE top_up_id = ?", cash));
        rejects("55000", () -> db.update("UPDATE top_ups SET top_up_id = ? WHERE top_up_id = ?",
                UUID.randomUUID(), cash));
        rejects("55000", () -> db.update("UPDATE top_ups SET kind = 'CARD_TOP_UP' WHERE top_up_id = ?", cash));
        rejects("55000", () -> db.update(
                "UPDATE top_ups SET created_at = created_at + interval '1s' WHERE top_up_id = ?", cash));
        assertEquals(1, db.update("UPDATE top_ups SET status = 'CONFIRMED' WHERE top_up_id = ?", card));
        assertEquals("CONFIRMED",
                db.queryForObject("SELECT status FROM top_ups WHERE top_up_id = ?", String.class, card));
        rejects("55000", () -> db.update("DELETE FROM top_ups WHERE top_up_id = ?", cash));
        rejects("55000", () -> db.execute("TRUNCATE top_ups CASCADE"));
    }

    @Test
    void preservesUnreferencedPaymentHistoryAndPayerScopedKey() {
        var db = jdbc(SCHEMA);
        var original = payer(db);
        var other = payer(db);
        var catalog = catalog(db);
        String key = "preserved-key";
        var payment = payment(db, original, catalog, key);
        rejects("55000", () -> db.update("DELETE FROM payments WHERE payment_id = ?", payment));
        rejects("55000", () -> db.execute("TRUNCATE payments CASCADE"));
        rejects("55000", () -> db.update("UPDATE payments SET payer_account_id = ?, payer_wallet_id = ? "
                + "WHERE payment_id = ?", other.accountId(), other.walletId(), payment));
        rejects("55000", () -> db.update("UPDATE payments SET idempotency_key = 'edited' WHERE payment_id = ?",
                payment));
        rejects("23505", () -> payment(db, original, catalog, key));
        assertNotEquals(payment, payment(db, other, catalog, key));
        assertEquals(key,
                db.queryForObject("SELECT idempotency_key FROM payments WHERE payment_id = ?", String.class, payment));
    }

    private static HoldFixture holdFixture(JdbcTemplate db) {
        var payer = payer(db);
        return new HoldFixture(payer, payment(db, payer, catalog(db), "hold-fixture"),
                bucket(db, payer.walletId(), "AVAILABLE", null), bucket(db, payer.walletId(), "HELD", null));
    }

    private static void rejectsMovementCommit(JdbcTemplate db, HoldFixture fixture, List<String> amounts,
            boolean finalize, String message) throws SQLException {
        var id = UUID.randomUUID();
        try (var connection = Objects.requireNonNull(db.getDataSource()).getConnection()) {
            connection.setAutoCommit(false);
            var tx = transactionJdbc(connection);
            insertMovement(tx, id, fixture.payer(), "HOLD", fixture.payment(), null, null, id.toString());
            for (int i = 0; i < amounts.size(); i++) {
                insertEntry(tx, id, i + 1, i == 0 ? fixture.available() : fixture.held(), amounts.get(i));
            }
            if (finalize) {
                finalizeMovement(tx, id);
            }
            // All writes above must succeed. The constraint is asserted at JDBC commit.
            var error = assertThrows(SQLException.class, connection::commit);
            assertEquals("23514", error.getSQLState());
            assertTrue(error.getMessage().contains(message), error::getMessage);
            connection.rollback();
        }
        assertNoMovementOrEntries(db, id);
    }

    private static void assertNoMovementOrEntries(JdbcTemplate db, UUID id) {
        assertEquals(0, db.queryForObject(
                "SELECT count(*) FROM financial_movements WHERE movement_id = ?", Integer.class, id));
        assertEquals(0, db.queryForObject(
                "SELECT count(*) FROM ledger_entries WHERE movement_id = ?", Integer.class, id));
    }

    private static void assertFinalizedHold(JdbcTemplate db, UUID id) {
        assertEquals(Boolean.TRUE, db.queryForObject(
                "SELECT finalized FROM financial_movements WHERE movement_id = ?", Boolean.class, id));
        assertEquals(2, db.queryForObject(
                "SELECT count(*) FROM ledger_entries WHERE movement_id = ?", Integer.class, id));
        assertEquals(new BigDecimal("0.00"), db.queryForObject(
                "SELECT sum(signed_amount) FROM ledger_entries WHERE movement_id = ?", BigDecimal.class, id));
    }

    private static JdbcTemplate transactionJdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }

    private static void boundedWaits(JdbcTemplate db) {
        db.execute("SET LOCAL statement_timeout = '4s'");
        db.execute("SET LOCAL lock_timeout = '750ms'");
    }

    private void assertCompatibleVersions(List<String> versions) {
        assertEquals(VERSIONS, versions);
    }
    private static Flyway flyway(String schema, String target) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema).locations("classpath:db/migration").target(target).load();
    }

    private static JdbcTemplate jdbc(String schema) {
        return new JdbcTemplate(new DriverManagerDataSource(
                jdbcUrl(schema), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private static String jdbcUrl(String schema) {
        var url = POSTGRES.getJdbcUrl();
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private static List<String> appliedVersions(JdbcTemplate db) {
        return db.queryForList("""
                SELECT version FROM flyway_schema_history
                WHERE success AND version IS NOT NULL ORDER BY installed_rank
                """, String.class);
    }

    private static void rejects(String sqlState, Executable operation) {
        var error = assertThrows(DataAccessException.class, operation);
        assertEquals(sqlState, assertInstanceOf(SQLException.class, error.getMostSpecificCause()).getSQLState(),
                error::getMessage);
    }

    private static Payer payer(JdbcTemplate db) {
        return payer(db, "CUSTOMER");
    }

    private static Payer payer(JdbcTemplate db, String role) {
        var account = account(db, role);
        var wallet = UUID.randomUUID();
        db.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", wallet, account);
        return new Payer(account, wallet);
    }

    private static UUID account(JdbcTemplate db, String role) {
        var id = UUID.randomUUID();
        db.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, 'Test Payer', ?)",
                id, nextPhone(), role);
        return id;
    }

    private static String nextPhone() {
        return "+20100000" + PHONE_SUFFIX.incrementAndGet();
    }

    private static Catalog catalog(JdbcTemplate db) {
        var biller = UUID.randomUUID();
        var service = UUID.randomUUID();
        db.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'Test Biller')",
                biller, "test-" + biller);
        db.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name)
                VALUES (?, ?, 'ELECTRIC', 'Electric')
                """, service, biller);
        return new Catalog(biller, service);
    }

    private static UUID feeRule(JdbcTemplate db, UUID service, String kind, String fixed, String rate, String min) {
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee, percentage_rate, minimum_fee)
                VALUES (?, ?, ?, CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric))
                """, id, service, kind, fixed, rate, min);
        return id;
    }

    private static UUID quote(JdbcTemplate db, Payer payer, Catalog catalog, String principal, String fee,
            String total) {
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code,
                    provider_service_code, subscriber_fields, principal, fee, total, pricing_business_date,
                    pricing_evidence_ref, inquiry_evidence_ref, expires_at)
                VALUES (?, ?, ?, ?, ?, 'ELECTRIC', '{"meter":"test"}', CAST(? AS numeric), CAST(? AS numeric),
                    CAST(? AS numeric), DATE '2026-12-06', 'pricing-1', 'inquiry-1',
                    CURRENT_TIMESTAMP + INTERVAL '5 min')
                """, id, payer.accountId(), catalog.serviceId(), catalog.billerId(), "test-" + catalog.billerId(),
                principal, fee, total);
        return id;
    }

    private static UUID payment(JdbcTemplate db, Payer payer, Catalog catalog, String key) {
        return insertPayment(db, payer, catalog, quote(db, payer, catalog, "350.00", "2.50", "352.50"), key,
                "INITIATED");
    }

    private static UUID insertPayment(JdbcTemplate db, Payer payer, Catalog catalog, UUID quote, String key,
            String status) {
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO payments (payment_id, public_reference, payer_account_id, payer_wallet_id, quote_id,
                    biller_id, idempotency_key, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, id.toString(), payer.accountId(), payer.walletId(), quote, catalog.billerId(), key, status);
        return id;
    }

    private static UUID topUp(JdbcTemplate db, UUID destination, UUID source, String kind, String reference,
            String key) {
        return topUp(db, destination, source, kind, reference, key, "CONFIRMED");
    }

    private static UUID topUp(JdbcTemplate db, UUID destination, UUID source, String kind, String reference,
            String key, String status) {
        var id = UUID.randomUUID();
        db.update("""
                INSERT INTO top_ups (top_up_id, destination_wallet_id, source_agent_wallet_id, kind, merchant_reference,
                    transfer_key, amount, status) VALUES (?, ?, ?, ?, ?, ?, 352.50, ?)
                """, id, destination, source, kind, reference, key, status);
        return id;
    }

    private static UUID movement(JdbcTemplate db, Payer payer, String kind, UUID payment, UUID hold, UUID funding,
            String key) {
        var id = UUID.randomUUID();
        inTransaction(db, () -> {
            insertMovement(db, id, payer, kind, payment, hold, funding, key);
            postFixtureEntries(db, id, payer, kind, payment);
            finalizeMovement(db, id);
        });
        return id;
    }

    private static void inTransaction(JdbcTemplate db, Runnable writes) {
        var manager = new DataSourceTransactionManager(Objects.requireNonNull(db.getDataSource()));
        new TransactionTemplate(manager).executeWithoutResult(status -> writes.run());
    }

    private static void insertMovement(JdbcTemplate db, UUID id, Payer payer, String kind, UUID payment, UUID hold,
            UUID funding, String key) {
        var hasHoldMaterial = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'financial_movements'
                        AND column_name = 'biller_code')
                """, Boolean.class));
        if (!hasHoldMaterial) {
            db.update("""
                    INSERT INTO financial_movements (movement_id, wallet_id, kind, payment_id, hold_movement_id,
                        top_up_id, operation_key) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, id, payer.walletId(), kind, payment, hold, funding, key);
            return;
        }
        db.update("""
                INSERT INTO financial_movements (movement_id, wallet_id, kind, payment_id, hold_movement_id,
                    top_up_id, operation_key, biller_code, principal_amount, fee_amount)
                SELECT ?, ?, ?, ?, ?, ?, ?,
                    CASE WHEN ? = 'HOLD' THEN COALESCE(quote.biller_code, 'test-biller') END,
                    CASE WHEN ? = 'HOLD' THEN COALESCE(quote.principal, 352.50) END,
                    CASE WHEN ? = 'HOLD' THEN COALESCE(quote.fee, 0.00) END
                FROM (SELECT 1) seed
                LEFT JOIN payments payment ON payment.payment_id = ?
                LEFT JOIN payment_quotes quote ON quote.quote_id = payment.quote_id
                """, id, payer.walletId(), kind, payment, hold, funding, key, kind, kind, kind, payment);
    }

    private static void finalizeMovement(JdbcTemplate db, UUID movement) {
        assertEquals(1, db.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movement));
    }

    private static void postFixtureEntries(JdbcTemplate db, UUID id, Payer payer, String kind, UUID payment) {
        var available = bucket(db, payer.walletId(), "AVAILABLE", null);
        switch (kind) {
            case "CARD_TOP_UP" -> {
                insertEntry(db, id, 1, bucket(db, null, "CARD_CLEARING", "test-card-clearing"), "-352.50");
                insertEntry(db, id, 2, available, "352.50");
            }
            case "HOLD" -> {
                insertEntry(db, id, 1, available, "-352.50");
                insertEntry(db, id, 2, bucket(db, payer.walletId(), "HELD", null), "352.50");
            }
            case "CAPTURE" -> {
                var biller = db.queryForObject("SELECT biller_id FROM payments WHERE payment_id = ?", UUID.class,
                        payment);
                insertEntry(db, id, 1, bucket(db, payer.walletId(), "HELD", null), "-352.50");
                insertEntry(db, id, 2, bucket(db, null, "BILLER_PAYABLE", "test-biller-" + biller), "350.00");
                insertEntry(db, id, 3, bucket(db, null, "FEE_INCOME", "test-fee-income"), "2.50");
            }
            case "RELEASE" -> {
                insertEntry(db, id, 1, bucket(db, payer.walletId(), "HELD", null), "-352.50");
                insertEntry(db, id, 2, available, "352.50");
            }
            case "COMMISSION" -> {
                insertEntry(db, id, 1, bucket(db, null, "FEE_INCOME", "test-fee-income"), "-1.00");
                insertEntry(db, id, 2, available, "1.00");
            }
            default -> throw new IllegalArgumentException("No posting fixture for " + kind);
        }
    }

    private static void insertEntry(JdbcTemplate db, UUID movement, int line, UUID account, String amount) {
        db.update("""
                INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount)
                VALUES (?, ?, ?, CAST(? AS numeric))
                """, movement, line, account, amount);
    }

    private static UUID bucket(JdbcTemplate db, UUID wallet, String kind, String code) {
        db.update("""
                INSERT INTO ledger_accounts (ledger_account_id, wallet_id, kind, system_code) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), wallet, kind, code);
        if (wallet != null) {
            return db.queryForObject("SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ? AND kind = ?",
                    UUID.class, wallet, kind);
        }
        return db.queryForObject("SELECT ledger_account_id FROM ledger_accounts WHERE system_code = ?", UUID.class,
                code);
    }

    private record Payer(UUID accountId, UUID walletId) {
    }

    private record Catalog(UUID billerId, UUID serviceId) {
    }

    private record HoldFixture(Payer payer, UUID payment, UUID available, UUID held) {
    }
}
