package com.paylink.paylink.accounts.infrastructure;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.shared.ContractIds.WalletId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

    private AccountId saveAccount() {
        var id = new AccountId(UUID.randomUUID());
        repository.saveAndFlush(new AccountEntity(id, "+201001" + PHONE_SUFFIX.incrementAndGet(), "Sama Sayed",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        return id;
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
