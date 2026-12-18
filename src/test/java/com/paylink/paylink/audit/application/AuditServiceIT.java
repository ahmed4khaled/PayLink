package com.paylink.paylink.audit.application;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.audit.api.AuditPort.AuditId;
import com.paylink.paylink.audit.application.AuditService.FactConflictException;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AuditServiceIT {
    private static final Instant AT = Instant.parse("2026-12-07T09:10:11.123456789Z");
    private static final Instant STORED_AT = Instant.parse("2026-12-07T09:10:11.123456Z");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(2000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private AuditPort audit;

    @Autowired
    private JdbcTemplate jdbc;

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
    void configureCaller() {
        assertInstanceOf(JpaTransactionManager.class, transactionManager);
        transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void commitsAuthenticatedFactWithStructuredFieldsAndNoMovement() {
        var account = UUID.randomUUID();
        var actor = new Authenticated(new AccountId(account), AccountRole.ADMIN, correlation());
        var fact = fact(actor, Optional.empty());
        var id = transactions.execute(status -> {
            insertAccount(account, "ADMIN");
            return audit.append(fact);
        });

        var row = row(fact);
        assertEquals(new AuditId(fact.factId()), id);
        assertEquals(fact.factId(), row.get("fact_id"));
        assertEquals("AUTHENTICATED", row.get("actor_type"));
        assertEquals(account, row.get("actor_account_id"));
        assertNull(row.get("actor_component"));
        assertEquals(fact.action(), row.get("action"));
        assertEquals(fact.reasonCode(), row.get("reason_code"));
        assertEquals(fact.source(), row.get("source_module"));
        assertEquals(fact.objectReference(), row.get("object_reference"));
        assertEquals(actor.correlationId().value(), row.get("correlation_id"));
        assertNull(row.get("movement_id"));
        assertEquals(STORED_AT, jdbc.queryForObject("SELECT occurred_at FROM audit_log_entries WHERE fact_id = ?",
                (rs, number) -> rs.getObject(1, OffsetDateTime.class).toInstant(), fact.factId()));
        assertEquals(1, accountCount(account));

        var differentAccount = UUID.randomUUID();
        insertAccount(differentAccount, "ADMIN");
        var differentActor = new Authenticated(new AccountId(differentAccount), actor.role(), actor.correlationId());
        assertThrows(FactConflictException.class, () -> appendInTransaction(rebasedActor(fact, differentActor)));
        assertEquals(account, row(fact).get("actor_account_id"));
    }

    @Test
    void persistsSystemActorAndOptionalMovementInTheCallerTransaction() {
        var actor = new SystemActor("card-settlement", correlation());
        var fact = transactions.execute(status -> {
            var movement = insertFinalizedCardFunding();
            var submitted = fact(actor, Optional.of(movement));
            assertEquals(new AuditId(submitted.factId()), audit.append(submitted));
            return submitted;
        });

        var row = row(fact);
        assertEquals("SYSTEM", row.get("actor_type"));
        assertNull(row.get("actor_account_id"));
        assertEquals(actor.component(), row.get("actor_component"));
        assertEquals(actor.correlationId().value(), row.get("correlation_id"));
        assertEquals(fact.movementId().orElseThrow(), row.get("movement_id"));
    }

    @Test
    void returnsTheOriginalIdForReplayWithinTheSameStoredMicrosecond() {
        var fact = systemFact();
        var original = appendInTransaction(fact);
        var sameMicrosecond = new AuditFact(fact.factId(), fact.actor(), fact.action(), fact.reasonCode(),
                AT.plusNanos(200), fact.source(), fact.objectReference(), fact.movementId());

        assertEquals(original, appendInTransaction(fact));
        assertEquals(original, appendInTransaction(sameMicrosecond));
        assertEquals(1, factCount(fact));
    }

    @Test
    void rejectsChangesToStoredFactMaterialAndKeepsTheOriginalRow() {
        var actor = new SystemActor("card-settlement", correlation());
        var fact = fact(actor, Optional.empty());
        appendInTransaction(fact);
        var originalRow = row(fact);
        var changes = List.of(
                new AuditFact(fact.factId(), actor, "OTHER_ACTION", fact.reasonCode(), AT, fact.source(),
                        fact.objectReference(), fact.movementId()),
                changedReason(fact),
                new AuditFact(fact.factId(), actor, fact.action(), fact.reasonCode(), AT.plusNanos(1000),
                        fact.source(), fact.objectReference(), fact.movementId()),
                new AuditFact(fact.factId(), actor, fact.action(), fact.reasonCode(), AT, "OTHER_SOURCE",
                        fact.objectReference(), fact.movementId()),
                new AuditFact(fact.factId(), actor, fact.action(), fact.reasonCode(), AT, fact.source(),
                        "other-object", fact.movementId()),
                rebasedActor(fact, new SystemActor("other-component", actor.correlationId())),
                rebasedActor(fact, new SystemActor(actor.component(), correlation())),
                rebasedActor(fact, new Authenticated(new AccountId(UUID.randomUUID()), AccountRole.ADMIN,
                        actor.correlationId())),
                new AuditFact(fact.factId(), actor, fact.action(), fact.reasonCode(), AT, fact.source(),
                        fact.objectReference(), Optional.of(UUID.randomUUID())));

        for (var changed : changes) {
            assertThrows(FactConflictException.class, () -> appendInTransaction(changed));
        }
        assertEquals(originalRow, row(fact));
        assertEquals(1, factCount(fact));
    }

    @Test
    void rejectsAppendWithoutACallerTransaction() {
        var fact = systemFact();
        assertThrows(IllegalTransactionStateException.class, () -> audit.append(fact));
        assertEquals(0, factCount(fact));
    }

    @Test
    void callerRollbackRemovesTheAuditFactAndItsCompanionWrite() {
        var fact = systemFact();
        var account = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            insertAccount(account, "CUSTOMER");
            audit.append(fact);
            assertEquals(1, factCount(fact));
            status.setRollbackOnly();
        });

        assertEquals(0, factCount(fact));
        assertEquals(0, accountCount(account));
    }

    @Test
    void auditForeignKeyFailureRollsBackOtherCallerWrites() {
        var fact = fact(new SystemActor("card-settlement", correlation()), Optional.of(UUID.randomUUID()));
        var account = UUID.randomUUID();
        var error = assertThrows(DataIntegrityViolationException.class, () ->
                transactions.executeWithoutResult(status -> {
                    insertAccount(account, "CUSTOMER");
                    audit.append(fact);
                }));

        assertEquals("23503", assertInstanceOf(SQLException.class, error.getMostSpecificCause()).getSQLState());
        assertEquals(0, accountCount(account));
        assertEquals(0, factCount(fact));
    }

    @Test
    void catchingConflictInsideCallerCannotCommitOtherWrites() {
        var fact = systemFact();
        appendInTransaction(fact);
        var account = UUID.randomUUID();
        assertThrows(UnexpectedRollbackException.class, () -> transactions.executeWithoutResult(status -> {
            insertAccount(account, "CUSTOMER");
            assertThrows(FactConflictException.class, () -> audit.append(changedReason(fact)));
        }));

        assertEquals(0, accountCount(account));
        assertEquals(fact.reasonCode(), row(fact).get("reason_code"));
        assertEquals(1, factCount(fact));
    }

    @Test
    @Timeout(20)
    void concurrentIdenticalFactWaitsForTheWinnerAndReplaysIt() throws InterruptedException {
        var fact = systemFact();
        race(fact, fact, pending -> assertEquals(new AuditId(fact.factId()),
                assertDoesNotThrow(() -> pending.get(8, SECONDS))));
        assertEquals(1, factCount(fact));
    }

    @Test
    @Timeout(20)
    void concurrentConflictingFactWaitsThenFailsWithoutOverwriting() throws InterruptedException {
        var fact = systemFact();
        race(fact, changedReason(fact), pending -> {
            var failure = assertThrows(ExecutionException.class, () -> pending.get(8, SECONDS));
            assertInstanceOf(FactConflictException.class, failure.getCause());
        });
        assertEquals(fact.reasonCode(), row(fact).get("reason_code"));
        assertEquals(1, factCount(fact));
    }

    private void race(AuditFact winner, AuditFact contender, Consumer<Future<AuditId>> verify)
            throws InterruptedException {
        var workers = Executors.newSingleThreadExecutor();
        try {
            var pending = transactions.execute(status -> {
                int winnerBackend = backend();
                assertEquals(new AuditId(winner.factId()), audit.append(winner));
                var contenderBackend = new CompletableFuture<Integer>();
                var submission = workers.submit(() -> transactions.execute(other -> {
                    jdbc.execute("SET LOCAL lock_timeout = '8s'");
                    jdbc.execute("SET LOCAL statement_timeout = '10s'");
                    contenderBackend.complete(backend());
                    return audit.append(contender);
                }));
                int blocked = assertDoesNotThrow(() -> contenderBackend.get(4, SECONDS));
                assertNotEquals(winnerBackend, blocked);
                awaitBlocking(blocked, winnerBackend);
                return submission;
            });
            // The winner is committed before inspecting the waiting submission.
            verify.accept(pending);
        } finally {
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(5, SECONDS));
        }
    }

    private void awaitBlocking(int blocked, int blocker) {
        long deadline = System.nanoTime() + SECONDS.toNanos(4);
        do {
            var waiting = jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, blocker, blocked);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            assertDoesNotThrow(() -> Thread.sleep(20));
        } while (System.nanoTime() < deadline);
        fail("Contender did not wait on the winner's open transaction");
    }

    private int backend() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private AuditId appendInTransaction(AuditFact fact) {
        return transactions.execute(status -> audit.append(fact));
    }

    private Map<String, Object> row(AuditFact fact) {
        return jdbc.queryForMap("SELECT * FROM audit_log_entries WHERE fact_id = ?", fact.factId());
    }

    private int factCount(AuditFact fact) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE fact_id = ?", Integer.class,
                fact.factId());
    }

    private int accountCount(UUID account) {
        return jdbc.queryForObject("SELECT count(*) FROM accounts WHERE account_id = ?", Integer.class, account);
    }

    private void insertAccount(UUID id, String role) {
        jdbc.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, ?, ?)",
                id, "+201002" + PHONE_SUFFIX.incrementAndGet(), "Audit Fixture", role);
    }

    private UUID insertFinalizedCardFunding() {
        var account = UUID.randomUUID();
        var wallet = UUID.randomUUID();
        var available = UUID.randomUUID();
        var clearing = UUID.randomUUID();
        var topUp = UUID.randomUUID();
        var movement = UUID.randomUUID();
        insertAccount(account, "CUSTOMER");
        jdbc.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", wallet, account);
        jdbc.update("""
                INSERT INTO ledger_accounts (ledger_account_id, wallet_id, kind, system_code)
                VALUES (?, ?, 'AVAILABLE', NULL), (?, NULL, 'CARD_CLEARING', ?)
                """, available, wallet, clearing, "clearing-" + clearing);
        jdbc.update("""
                INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, status)
                VALUES (?, ?, 'CARD_TOP_UP', ?, 352.50, 'CONFIRMED')
                """, topUp, wallet, "topup-" + topUp);
        jdbc.update("""
                INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id)
                VALUES (?, ?, ?, 'CARD_TOP_UP', ?)
                """, movement, "funding-" + movement, wallet, topUp);
        jdbc.update("""
                INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount)
                VALUES (?, 1, ?, -352.50), (?, 2, ?, 352.50)
                """, movement, clearing, movement, available);
        jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movement);
        return movement;
    }

    private static AuditFact systemFact() {
        return fact(new SystemActor("card-settlement", correlation()), Optional.empty());
    }

    private static AuditFact fact(ActorContext actor, Optional<UUID> movement) {
        return new AuditFact(UUID.randomUUID(), actor, "RECORD", "REQUESTED", AT,
                "WALLET", "wallet-ref", movement);
    }

    private static AuditFact changedReason(AuditFact fact) {
        return new AuditFact(fact.factId(), fact.actor(), fact.action(), "OTHER_REASON", fact.occurredAt(),
                fact.source(), fact.objectReference(), fact.movementId());
    }

    private static AuditFact rebasedActor(AuditFact fact, ActorContext actor) {
        return new AuditFact(fact.factId(), actor, fact.action(), fact.reasonCode(), fact.occurredAt(),
                fact.source(), fact.objectReference(), fact.movementId());
    }

    private static CorrelationId correlation() {
        return new CorrelationId(UUID.randomUUID());
    }
}
