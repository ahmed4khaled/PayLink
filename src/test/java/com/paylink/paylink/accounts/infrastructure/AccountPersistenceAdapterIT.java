package com.paylink.paylink.accounts.infrastructure;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort.VelocityBlockCommand;
import com.paylink.paylink.accounts.application.AccountBlockManagementService;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AccountPersistenceAdapterIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(5000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private AccountPort accounts;

    @Autowired
    private AccountRepository repository;

    @Autowired
    private AccountBlockManagementService blockManagement;

    @Autowired
    private AccountVelocityBlockPort velocityBlocks;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void getReturnsNoWalletWhenTheAccountHasNotBeenProvisioned() {
        var accountId = saveAccount();

        var view = accounts.get(accountId);

        assertEquals(accountId, view.accountId());
        assertEquals(AccountRole.CUSTOMER, view.role());
        assertEquals(VerificationLevel.BASIC, view.verificationLevel());
        assertTrue(view.personalWalletId().isEmpty());
    }

    @Test
    void admissionSnapshotMapsThePersonalWalletAndActiveBlock() {
        var accountId = saveAccount();
        var walletId = UUID.randomUUID();
        jdbc.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", walletId, accountId.value());
        jdbc.update("""
                INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at)
                VALUES (?, ?, 'MANUAL', 'TEST_BLOCK', CURRENT_TIMESTAMP - INTERVAL '1 minute')
                """, UUID.randomUUID(), accountId.value());

        var snapshot = new TransactionTemplate(transactionManager).execute(
                status -> accounts.lockForAdmission(accountId));

        assertNotNull(snapshot);
        assertEquals(accountId, snapshot.account().accountId());
        assertEquals(AccountRole.CUSTOMER, snapshot.account().role());
        assertEquals(VerificationLevel.BASIC, snapshot.account().verificationLevel());
        assertEquals(java.util.Optional.of(new WalletId(walletId)), snapshot.account().personalWalletId());
        assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
    }

    @Test
    void expiredOrLiftedBlocksDoNotBlockAdmission() {
        var accountId = saveAccount();
        jdbc.update("""
                INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at, expires_at)
                VALUES (?, ?, 'VELOCITY', 'EXPIRED', CURRENT_TIMESTAMP - INTERVAL '2 minutes',
                    CURRENT_TIMESTAMP - INTERVAL '1 minute')
                """, UUID.randomUUID(), accountId.value());
        jdbc.update("""
                INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at, lifted_at)
                VALUES (?, ?, 'MANUAL', 'LIFTED', CURRENT_TIMESTAMP - INTERVAL '2 minutes', CURRENT_TIMESTAMP)
                """, UUID.randomUUID(), accountId.value());
        jdbc.update("""
                INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at)
                VALUES (?, ?, 'MANUAL', 'NOT_STARTED', CURRENT_TIMESTAMP + INTERVAL '1 minute')
                """, UUID.randomUUID(), accountId.value());

        var snapshot = new TransactionTemplate(transactionManager).execute(
                status -> accounts.lockForAdmission(accountId));

        assertNotNull(snapshot);
        assertEquals(AdmissionBlockStatus.CLEAR, snapshot.blockStatus());
    }

    @Test
    void lockForAdmissionRequiresAndRetainsTheCallersTransaction() throws InterruptedException {
        var accountId = saveAccount();
        assertThrows(IllegalTransactionStateException.class, () -> accounts.lockForAdmission(accountId));

        var transactions = new TransactionTemplate(transactionManager);
        var contender = Executors.newSingleThreadExecutor();
        try {
            transactions.executeWithoutResult(status -> {
                assertEquals(accountId, accounts.lockForAdmission(accountId).account().accountId());
                var competingLock = contender.submit(() -> transactions.execute(inner -> {
                    jdbc.queryForObject("SELECT set_config('lock_timeout', '900ms', true)", String.class);
                    return accounts.lockForAdmission(accountId).account().accountId();
                }));
                var failure = assertThrows(ExecutionException.class, () -> competingLock.get(8, SECONDS));
                var sqlFailure = cause(failure, SQLException.class);
                assertNotNull(sqlFailure);
                assertEquals("55P03", sqlFailure.getSQLState());
            });

            var afterRelease = transactions.execute(status -> accounts.lockForAdmission(accountId));
            assertNotNull(afterRelease);
            assertEquals(accountId, afterRelease.account().accountId());
        } finally {
            contender.shutdownNow();
            assertTrue(contender.awaitTermination(8, SECONDS));
        }
    }

    @Test
    void lockForAdmissionReadsCommittedAccountAndBlockStateAfterWaitingForTheRowLock() throws Exception {
        var accountId = saveAccount();
        var transactions = new TransactionTemplate(transactionManager);
        var rowLocked = new CountDownLatch(1);
        var contenderStarted = new CountDownLatch(1);
        var releaseLock = new CountDownLatch(1);
        var holder = Executors.newSingleThreadExecutor();
        var contender = Executors.newSingleThreadExecutor();

        try {
            Future<?> update = holder.submit(() -> transactions.executeWithoutResult(status -> {
                assertTrue(repository.lockById(accountId.value()).isPresent());
                jdbc.update("UPDATE accounts SET verification_level = 'VERIFIED' WHERE account_id = ?",
                        accountId.value());
                jdbc.update("""
                        INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at)
                        VALUES (?, ?, 'MANUAL', 'CONCURRENT_UPDATE', CURRENT_TIMESTAMP)
                        """, UUID.randomUUID(), accountId.value());
                rowLocked.countDown();
                try {
                    assertTrue(releaseLock.await(8, SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            assertTrue(rowLocked.await(8, SECONDS));

            Future<AccountPort.AccountSnapshot> waitingSnapshot = contender.submit(() -> {
                contenderStarted.countDown();
                return transactions.execute(status -> accounts.lockForAdmission(accountId));
            });
            assertTrue(contenderStarted.await(8, SECONDS));
            assertThrows(TimeoutException.class,
                    () -> waitingSnapshot.get(250, java.util.concurrent.TimeUnit.MILLISECONDS));

            releaseLock.countDown();
            update.get(8, SECONDS);
            var snapshot = waitingSnapshot.get(8, SECONDS);

            assertEquals(VerificationLevel.VERIFIED, snapshot.account().verificationLevel());
            assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
        } finally {
            releaseLock.countDown();
            holder.shutdownNow();
            contender.shutdownNow();
            assertTrue(holder.awaitTermination(8, SECONDS));
            assertTrue(contender.awaitTermination(8, SECONDS));
        }
    }

    @Test
    void manualBlockHistoryPersistsIndefiniteCreateAndSelectedLiftWithAudit() {
        var targetId = saveAccount();
        var supportId = saveSupport();
        var actor = supportActor(supportId);
        var now = Instant.now();
        var created = blockManagement.createManualBlock(new AccountBlockManagementService.CreateManualBlock(
                targetId.value(), "POLICY_REVIEW", now, java.util.Optional.empty(),
                java.util.Optional.of("case-123")), actor);
        var second = blockManagement.createManualBlock(new AccountBlockManagementService.CreateManualBlock(
                targetId.value(), "RISK_REVIEW", now, java.util.Optional.of(now.plusSeconds(600)),
                java.util.Optional.empty()), actor);

        assertEquals(java.util.Optional.empty(), created.expiresAt());
        assertEquals(2, blockManagement.history(targetId.value(), actor).size());
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE object_reference IN (?, ?)",
                Integer.class, created.blockId().toString(), second.blockId().toString()) >= 2);

        var lifted = blockManagement.liftManualBlock(targetId.value(), created.blockId(), "REVIEW_CLEARED", actor);

        assertEquals(java.util.Optional.of(supportId.value()), lifted.liftedByAccountId());
        assertEquals(java.util.Optional.of("REVIEW_CLEARED"), lifted.liftReasonCode());
        assertEquals(2, blockManagement.history(targetId.value(), actor).size());
        var snapshot = new TransactionTemplate(transactionManager).execute(
                status -> accounts.lockForAdmission(targetId));
        assertNotNull(snapshot);
        assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                + "WHERE account_id = ? AND lifted_at IS NOT NULL", Integer.class, targetId.value()));
    }

    @Test
    void futureAndExpiredManualBlocksDoNotAffectAdmission() {
        var targetId = saveAccount();
        var supportId = saveSupport();
        var actor = supportActor(supportId);
        var now = Instant.now();
        blockManagement.createManualBlock(new AccountBlockManagementService.CreateManualBlock(targetId.value(),
                "FUTURE", now.plusSeconds(120), java.util.Optional.empty(), java.util.Optional.empty()), actor);
        blockManagement.createManualBlock(new AccountBlockManagementService.CreateManualBlock(targetId.value(),
                "EXPIRED", now.minusSeconds(120), java.util.Optional.of(now.minusSeconds(60)),
                java.util.Optional.empty()), actor);

        var snapshot = new TransactionTemplate(transactionManager).execute(
                status -> accounts.lockForAdmission(targetId));

        assertNotNull(snapshot);
        assertEquals(AdmissionBlockStatus.CLEAR, snapshot.blockStatus());
    }

    @Test
    void requiredAuditFailureRollsBackTheBlockWrite() {
        var targetId = saveAccount();
        var supportId = saveSupport();
        jdbc.execute("""
                CREATE FUNCTION reject_block_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'ACCOUNT_BLOCK_CREATED' THEN
                        RAISE EXCEPTION 'audit unavailable';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER reject_block_audit BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_block_audit()");
        try {
            var command = new AccountBlockManagementService.CreateManualBlock(targetId.value(), "POLICY_REVIEW",
                    Instant.now(), java.util.Optional.empty(), java.util.Optional.empty());
            assertThrows(RuntimeException.class,
                    () -> blockManagement.createManualBlock(command, supportActor(supportId)));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_blocks WHERE account_id = ?",
                    Integer.class, targetId.value()));
        } finally {
            jdbc.execute("DROP TRIGGER reject_block_audit ON audit_log_entries");
            jdbc.execute("DROP FUNCTION reject_block_audit()");
        }
    }

    @Test
    void concurrentCreatesArePreservedAndOnlyOneSelectedLiftWins() throws Exception {
        var targetId = saveAccount();
        var supportId = saveSupport();
        var actor = supportActor(supportId);
        var command = new AccountBlockManagementService.CreateManualBlock(targetId.value(), "POLICY_REVIEW",
                Instant.now(), java.util.Optional.empty(), java.util.Optional.empty());
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var firstCreate = executor.submit(() -> {
                start.await();
                return blockManagement.createManualBlock(command, actor);
            });
            var secondCreate = executor.submit(() -> {
                start.await();
                return blockManagement.createManualBlock(command, actor);
            });
            start.countDown();
            var createdOne = firstCreate.get(10, SECONDS);
            var createdTwo = secondCreate.get(10, SECONDS);
            assertEquals(2, blockManagement.history(targetId.value(), actor).size());

            var liftStart = new CountDownLatch(1);
            var firstLift = executor.submit(() -> {
                liftStart.await();
                return blockManagement.liftManualBlock(targetId.value(), createdOne.blockId(), "CLEARED", actor);
            });
            var secondLift = executor.submit(() -> {
                liftStart.await();
                return blockManagement.liftManualBlock(targetId.value(), createdOne.blockId(), "CLEARED", actor);
            });
            liftStart.countDown();
            var firstLiftSucceeded = completes(firstLift);
            var secondLiftSucceeded = completes(secondLift);
            assertTrue(firstLiftSucceeded ^ secondLiftSucceeded);
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                    + "WHERE account_id = ? AND lifted_at IS NOT NULL", Integer.class, targetId.value()));
            assertEquals(createdTwo.accountId(), createdOne.accountId());
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(8, SECONDS));
        }
    }

    @Test
    void velocityBlockKeepsFraudExpiryAndCannotBeRenewed() {
        var payerId = saveAccount();
        var actor = payerActor(payerId);
        var attemptedAt = Instant.now();
        var expiry = attemptedAt.plusSeconds(600);
        var first = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()), attemptedAt, expiry, actor);
        var laterAttempt = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()),
                attemptedAt.plusSeconds(60), expiry.plusSeconds(60), actor);

        var created = new TransactionTemplate(transactionManager)
                .execute(status -> velocityBlocks.createVelocityBlock(first));
        var renewed = new TransactionTemplate(transactionManager)
                .execute(status -> velocityBlocks.createVelocityBlock(laterAttempt));

        assertEquals(Boolean.TRUE, created);
        assertEquals(Boolean.FALSE, renewed);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                + "WHERE account_id = ? AND kind = 'VELOCITY'", Integer.class, payerId.value()));
        var storedExpiry = jdbc.queryForObject("SELECT expires_at FROM account_blocks "
                + "WHERE account_id = ? AND kind = 'VELOCITY'", Timestamp.class, payerId.value());
        assertNotNull(storedExpiry);
        assertEquals(expiry.truncatedTo(java.time.temporal.ChronoUnit.MICROS), storedExpiry.toInstant());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries "
                + "WHERE action = 'ACCOUNT_VELOCITY_BLOCK_CREATED' AND object_reference = "
                + "(SELECT block_id::text FROM account_blocks WHERE account_id = ? AND kind = 'VELOCITY')",
                Integer.class, payerId.value()));
    }

    @Test
    void velocityBlockRequiresThePaymentCallerTransaction() {
        var payerId = saveAccount();
        var attemptedAt = Instant.now();
        var command = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()), attemptedAt,
                attemptedAt.plusSeconds(600), payerActor(payerId));

        assertThrows(IllegalTransactionStateException.class, () -> velocityBlocks.createVelocityBlock(command));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                + "WHERE account_id = ? AND kind = 'VELOCITY'", Integer.class, payerId.value()));
    }

    @Test
    void manualLiftDoesNotLiftAnIndependentVelocityBlock() {
        var payerId = saveAccount();
        var supportId = saveSupport();
        var payer = payerActor(payerId);
        var start = Instant.now();
        var velocity = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()), start,
                start.plusSeconds(600), payer);
        new TransactionTemplate(transactionManager).execute(status -> velocityBlocks.createVelocityBlock(velocity));
        var manual = blockManagement.createManualBlock(new AccountBlockManagementService.CreateManualBlock(
                payerId.value(), "MANUAL_REVIEW", start, java.util.Optional.empty(), java.util.Optional.empty()),
                supportActor(supportId));

        blockManagement.liftManualBlock(payerId.value(), manual.blockId(), "CLEARED", supportActor(supportId));

        var snapshot = new TransactionTemplate(transactionManager).execute(status -> accounts.lockForAdmission(payerId));
        assertNotNull(snapshot);
        assertEquals(AdmissionBlockStatus.BLOCKED, snapshot.blockStatus());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks WHERE account_id = ? "
                + "AND kind = 'VELOCITY' AND lifted_at IS NULL", Integer.class, payerId.value()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks WHERE block_id = ? "
                + "AND kind = 'MANUAL' AND lifted_at IS NOT NULL", Integer.class, manual.blockId()));
    }

    @Test
    void concurrentVelocityRequestsCreateOneBlockAndOneAudit() throws Exception {
        var payerId = saveAccount();
        var actor = payerActor(payerId);
        var startAt = Instant.now();
        var command = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()), startAt,
                startAt.plusSeconds(600), actor);
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> {
                start.await();
                return new TransactionTemplate(transactionManager)
                        .execute(status -> velocityBlocks.createVelocityBlock(command));
            });
            var second = executor.submit(() -> {
                start.await();
                return new TransactionTemplate(transactionManager)
                        .execute(status -> velocityBlocks.createVelocityBlock(command));
            });
            start.countDown();
            var createdCount = (first.get(10, SECONDS) ? 1 : 0) + (second.get(10, SECONDS) ? 1 : 0);

            assertEquals(1, createdCount);
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                    + "WHERE account_id = ? AND kind = 'VELOCITY'", Integer.class, payerId.value()));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries "
                    + "WHERE action = 'ACCOUNT_VELOCITY_BLOCK_CREATED' AND object_reference = "
                    + "(SELECT block_id::text FROM account_blocks WHERE account_id = ? AND kind = 'VELOCITY')",
                    Integer.class, payerId.value()));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(8, SECONDS));
        }
    }

    @Test
    void velocityBlockAndAuditRollbackTogetherWhenAuditFails() {
        var payerId = saveAccount();
        var actor = payerActor(payerId);
        var startAt = Instant.now();
        var command = new VelocityBlockCommand(payerId, new PaymentId(UUID.randomUUID()), startAt,
                startAt.plusSeconds(600), actor);
        jdbc.execute("""
                CREATE FUNCTION reject_velocity_block_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'ACCOUNT_VELOCITY_BLOCK_CREATED' THEN
                        RAISE EXCEPTION 'audit unavailable';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER reject_velocity_block_audit BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_velocity_block_audit()");
        try {
            assertThrows(RuntimeException.class, () -> new TransactionTemplate(transactionManager)
                    .execute(status -> velocityBlocks.createVelocityBlock(command)));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_blocks "
                    + "WHERE account_id = ? AND kind = 'VELOCITY'", Integer.class, payerId.value()));
        } finally {
            jdbc.execute("DROP TRIGGER reject_velocity_block_audit ON audit_log_entries");
            jdbc.execute("DROP FUNCTION reject_velocity_block_audit()");
        }
    }

    private AccountId saveAccount() {
        var id = new AccountId(UUID.randomUUID());
        repository.saveAndFlush(new AccountEntity(id, "+201001" + PHONE_SUFFIX.incrementAndGet(), "Sama Sayed",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        return id;
    }

    private AccountId saveSupport() {
        var id = new AccountId(UUID.randomUUID());
        repository.saveAndFlush(new AccountEntity(id, "+201002" + PHONE_SUFFIX.incrementAndGet(), "Support Agent",
                AccountRole.SUPPORT, VerificationLevel.VERIFIED));
        return id;
    }

    private static ActorContext.Authenticated payerActor(AccountId payerId) {
        return new ActorContext.Authenticated(payerId, AccountRole.CUSTOMER,
                new CorrelationId(UUID.randomUUID()));
    }

    private static ActorContext.Authenticated supportActor(AccountId id) {
        return new ActorContext.Authenticated(id, AccountRole.SUPPORT, new CorrelationId(UUID.randomUUID()));
    }

    private static boolean completes(Future<?> future) throws Exception {
        try {
            future.get(10, SECONDS);
            return true;
        } catch (ExecutionException expected) {
            return false;
        }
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
