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

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AccountRepositoryIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(3000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private AccountRepository accounts;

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
    void persistsAndReloadsAllAccountColumnsWithoutCreatingAWallet() {
        var account = new AccountEntity(new AccountId(UUID.randomUUID()), phone(), "Sama Sayed",
                AccountRole.CUSTOMER, VerificationLevel.BASIC);

        var saved = accounts.saveAndFlush(account);
        var reloaded = accounts.findById(saved.accountId().value()).orElseThrow();

        assertEquals(account.accountId(), reloaded.accountId());
        assertEquals(account.normalizedPhone(), reloaded.normalizedPhone());
        assertEquals(account.fullName(), reloaded.fullName());
        assertEquals(AccountRole.CUSTOMER, reloaded.role());
        assertEquals(VerificationLevel.BASIC, reloaded.verificationLevel());
        assertNotNull(reloaded.createdAt());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM wallets WHERE account_id = ?", Integer.class,
                reloaded.accountId().value()));
    }

    @Test
    void persistsEveryRoleAndVerificationLevelDefinedByTheAccountContract() {
        for (AccountRole role : AccountRole.values()) {
            for (VerificationLevel level : VerificationLevel.values()) {
                var account = new AccountEntity(new AccountId(UUID.randomUUID()), phone(), role.name(), role, level);
                accounts.saveAndFlush(account);
                var reloaded = accounts.findById(account.accountId().value()).orElseThrow();
                assertEquals(role, reloaded.role());
                assertEquals(level, reloaded.verificationLevel());
            }
        }
    }

    @Test
    void databaseConstraintsRejectDuplicatePhoneInvalidPhoneAndBlankName() {
        var phone = phone();
        accounts.saveAndFlush(new AccountEntity(new AccountId(UUID.randomUUID()), phone,
                "First Account", AccountRole.CUSTOMER, VerificationLevel.BASIC));

        assertThrows(DataIntegrityViolationException.class, () -> accounts.saveAndFlush(new AccountEntity(
                new AccountId(UUID.randomUUID()), phone, "Duplicate Phone", AccountRole.AGENT,
                VerificationLevel.BASIC)));
        assertThrows(DataIntegrityViolationException.class, () -> accounts.saveAndFlush(new AccountEntity(
                new AccountId(UUID.randomUUID()), "not-a-phone", "Invalid Phone", AccountRole.CUSTOMER,
                VerificationLevel.BASIC)));
        assertThrows(DataIntegrityViolationException.class, () -> accounts.saveAndFlush(new AccountEntity(
                new AccountId(UUID.randomUUID()), phone(), "   ", AccountRole.CUSTOMER,
                VerificationLevel.BASIC)));
    }

    @Test
    void lockByIdHoldsTheAccountRowUntilTheTransactionEnds() throws InterruptedException {
        var account = accounts.saveAndFlush(new AccountEntity(new AccountId(UUID.randomUUID()), phone(),
                "Locked Account", AccountRole.CUSTOMER, VerificationLevel.BASIC));
        var transactions = new TransactionTemplate(transactionManager);
        var contender = Executors.newSingleThreadExecutor();

        try {
            transactions.executeWithoutResult(status -> {
                assertTrue(accounts.lockById(account.accountId().value()).isPresent());
                var competingLock = contender.submit(() -> transactions.execute(inner -> {
                    jdbc.queryForObject("SELECT set_config('lock_timeout', '900ms', true)", String.class);
                    return accounts.lockById(account.accountId().value()).isPresent();
                }));
                var failure = assertThrows(ExecutionException.class, () -> competingLock.get(8, SECONDS));
                var sqlFailure = cause(failure, SQLException.class);
                assertNotNull(sqlFailure);
                assertEquals("55P03", sqlFailure.getSQLState());
            });

            Boolean lockAcquiredAfterRelease = transactions.execute(
                    status -> accounts.lockById(account.accountId().value()).isPresent());
            assertTrue(Boolean.TRUE.equals(lockAcquiredAfterRelease));
        } finally {
            contender.shutdownNow();
            assertTrue(contender.awaitTermination(8, SECONDS));
        }
    }

    private String phone() {
        return "+201001" + PHONE_SUFFIX.incrementAndGet();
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
