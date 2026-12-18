package com.paylink.paylink.auth.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountBlockEntity;
import com.paylink.paylink.accounts.infrastructure.AccountBlockRepository;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "paylink.auth.lockout.enabled=true")
class AuthenticationLockoutIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(1000);
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private AuthenticationUseCases authentication;
    @Autowired private AccountRepository accounts;
    @Autowired private AccountCredentialRepository credentials;
    @Autowired private CredentialService credentialService;
    @Autowired private LoginFailureRepository failures;
    @Autowired private AccountBlockRepository blocks;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void fifthConsecutiveFailureLocksForFifteenMinutesAndExpiryStartsFreshCounter() {
        var account = createAccount();
        for (int attempt = 1; attempt < 5; attempt++) {
            assertGenericFailure(account.phone(), "wrong");
            var state = failures.findById(account.id().value()).orElseThrow();
            assertEquals(attempt, state.failedAttempts());
            assertNull(state.lockedUntil());
        }
        assertGenericFailure(account.phone(), "wrong");
        var state = failures.findById(account.id().value()).orElseThrow();
        assertEquals(5, state.failedAttempts());
        assertNotNull(state.lockedUntil());
        assertTrue(state.lockedUntil().isAfter(Instant.now().plusSeconds(14 * 60)));
        assertEquals(0, loginSessionCount(account.id()));

        assertGenericFailure(account.phone(), "correct-password");
        assertEquals(5, failures.findById(account.id().value()).orElseThrow().failedAttempts());
        jdbc.update("UPDATE login_failures SET updated_at = CURRENT_TIMESTAMP - INTERVAL '2 seconds', "
                + "locked_until = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE account_id = ?",
                account.id().value());
        assertGenericFailure(account.phone(), "wrong");
        state = failures.findById(account.id().value()).orElseThrow();
        assertEquals(1, state.failedAttempts());
        assertNull(state.lockedUntil());
    }

    @Test
    void successfulLoginResetsCounterAndBlockRowsRemainIndependent() {
        var account = createAccount();
        assertGenericFailure(account.phone(), "wrong");
        assertGenericFailure(account.phone(), "wrong");
        assertEquals(2, failures.findById(account.id().value()).orElseThrow().failedAttempts());
        var now = Instant.now().minusSeconds(60);
        blocks.saveAndFlush(new AccountBlockEntity(UUID.randomUUID(), account.id().value(),
                AccountBlockEntity.Kind.MANUAL, "TEST_MANUAL", now, null, account.id().value(), "test"));
        blocks.saveAndFlush(new AccountBlockEntity(UUID.randomUUID(), account.id().value(),
                AccountBlockEntity.Kind.VELOCITY, "VELOCITY_LIMIT_EXCEEDED", now,
                now.plusSeconds(3600), account.id().value(), "test-payment"));

        authentication.login(command(account.phone(), "correct-password"));

        assertFalse(failures.existsById(account.id().value()));
        assertEquals(2, blocks.findByAccountIdOrderByCreatedAtDescIdDesc(account.id().value()).size());
    }

    @Test
    void concurrentFailuresAreSerializedAndCannotExceedTheThreshold() throws Exception {
        var account = createAccount();
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(5);
        try {
            var futures = new ArrayList<java.util.concurrent.Future<String>>();
            for (int i = 0; i < 5; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        authentication.login(command(account.phone(), "wrong"));
                        return "success";
                    } catch (AuthenticationFailedException failure) {
                        return failure.getMessage();
                    }
                }));
            }
            start.countDown();
            for (var future : futures) {
                assertEquals("Invalid phone number or password", future.get(45, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        var state = failures.findById(account.id().value()).orElseThrow();
        assertEquals(5, state.failedAttempts());
        assertNotNull(state.lockedUntil());
        assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE object_reference = ? "
                + "AND action IN ('AUTH_LOGIN_FAILED', 'AUTH_LOGIN_LOCKED')", Integer.class,
                account.id().value().toString()));
    }

    @Test
    void failedAttemptAuditFailureRollsBackCounterAndDoesNotCreateSession() {
        var account = createAccount();
        jdbc.execute("""
                CREATE FUNCTION reject_login_failure_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'AUTH_LOGIN_FAILED' THEN RAISE EXCEPTION 'injected audit failure'; END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER reject_login_failure_audit_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_login_failure_audit()");
        try {
            assertThrows(RuntimeException.class, () -> authentication.login(command(account.phone(), "wrong")));
            assertFalse(failures.existsById(account.id().value()));
        assertEquals(0, loginSessionCount(account.id()));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_login_failure_audit_trigger ON audit_log_entries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_login_failure_audit()");
        }
    }

    private TestAccount createAccount() {
        var id = new AccountId(UUID.randomUUID());
        var phone = "010" + String.format("%08d", PHONE_SUFFIX.incrementAndGet());
        accounts.saveAndFlush(new AccountEntity(id, "+20" + phone.substring(1), "Lockout test",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(id, credentialService.hash("correct-password")));
        return new TestAccount(id, phone);
    }

    private void assertGenericFailure(String phone, String password) {
        var failure = assertThrows(AuthenticationFailedException.class,
                () -> authentication.login(command(phone, password)));
        assertEquals("Invalid phone number or password", failure.getMessage());
    }

    private int loginSessionCount(AccountId accountId) {
        return jdbc.queryForObject("SELECT count(*) FROM login_sessions WHERE account_id = ?", Integer.class,
                accountId.value());
    }

    private static AuthenticationUseCases.LoginCommand command(String phone, String password) {
        return new AuthenticationUseCases.LoginCommand(phone, password,
                new CorrelationId(UUID.randomUUID()));
    }

    private record TestAccount(AccountId id, String phone) { }
}
