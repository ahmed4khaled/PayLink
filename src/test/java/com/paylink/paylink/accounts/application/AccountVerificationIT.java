package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext;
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
        properties = "paylink.accounts.verification.admin-approval-enabled=true")
class AccountVerificationIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(100_000_000);
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private AccountVerificationService verifications;
    @Autowired private AccountRepository accounts;
    @Autowired private AccountBlockRepository blocks;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void adminTransitionStoresEvidenceTrustedIdentityAndAuditWithoutChangingBlocks() {
        var admin = account(AccountRole.ADMIN, "admin");
        var customer = account(AccountRole.CUSTOMER, "customer");
        var now = Instant.now().minusSeconds(60);
        blocks.saveAndFlush(new AccountBlockEntity(UUID.randomUUID(), customer.value(), AccountBlockEntity.Kind.MANUAL,
                "MANUAL_REVIEW", now, null, admin.value(), "case-manual"));
        blocks.saveAndFlush(new AccountBlockEntity(UUID.randomUUID(), customer.value(), AccountBlockEntity.Kind.VELOCITY,
                "VELOCITY_LIMIT_EXCEEDED", now, now.plusSeconds(3600), admin.value(), "case-velocity"));

        var result = verifications.verify(customer.value(), "kyc:case-123", actor(admin, AccountRole.ADMIN));

        assertTrue(result.changed());
        assertEquals(VerificationLevel.VERIFIED, result.verificationLevel());
        assertEquals(admin.value(), result.evidence().verifiedByAccountId());
        assertTrue(result.evidence().verifiedAt().isBefore(Instant.now().plusSeconds(1)));
        assertEquals(VerificationLevel.VERIFIED, accounts.findById(customer.value()).orElseThrow().verificationLevel());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_verification_events WHERE account_id = ? "
                + "AND evidence_reference = ? AND verified_by_account_id = ?", Integer.class, customer.value(),
                "kyc:case-123", admin.value()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE action = 'ACCOUNT_VERIFIED' "
                + "AND object_reference = ?", Integer.class, result.evidence().eventId().toString()));
        assertEquals(2, blocks.findByAccountIdOrderByCreatedAtDescIdDesc(customer.value()).size());
    }

    @Test
    void repeatedVerificationIsIdempotentAndDoesNotDuplicateAudit() {
        var admin = account(AccountRole.ADMIN, "admin-replay");
        var customer = account(AccountRole.CUSTOMER, "customer-replay");
        var actor = actor(admin, AccountRole.ADMIN);

        var first = verifications.verify(customer.value(), "kyc:case-replay", actor);
        var repeated = verifications.verify(customer.value(), "kyc:case-replay", actor);

        assertTrue(first.changed());
        assertFalse(repeated.changed());
        assertEquals(first.evidence().eventId(), repeated.evidence().eventId());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE action = 'ACCOUNT_VERIFIED' "
                + "AND object_reference = ?", Integer.class, first.evidence().eventId().toString()));
        assertThrows(AccountVerificationService.VerificationConflictException.class,
                () -> verifications.verify(customer.value(), "kyc:other-reference", actor));
    }

    @Test
    void rejectsForgedAdminRoleSelfVerificationAndUntrustedEvidence() {
        var admin = account(AccountRole.ADMIN, "admin-guard");
        var customer = account(AccountRole.CUSTOMER, "customer-guard");
        assertThrows(SecurityException.class,
                () -> verifications.verify(customer.value(), "kyc:ref", actor(customer, AccountRole.ADMIN)));
        assertThrows(SecurityException.class,
                () -> verifications.verify(admin.value(), "kyc:ref", actor(admin, AccountRole.ADMIN)));
        assertThrows(IllegalArgumentException.class,
                () -> verifications.verify(customer.value(), "phone 01001234567", actor(admin, AccountRole.ADMIN)));
        assertEquals(VerificationLevel.BASIC, accounts.findById(customer.value()).orElseThrow().verificationLevel());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_verification_events WHERE account_id = ?",
                Integer.class, customer.value()));
    }

    @Test
    void concurrentRequestsCreateOneTransitionAndOneAuditEvent() throws Exception {
        var admin = account(AccountRole.ADMIN, "admin-race");
        var secondAdmin = account(AccountRole.ADMIN, "admin-race-second");
        var customer = account(AccountRole.CUSTOMER, "customer-race");
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<java.util.concurrent.Future<AccountVerificationService.VerificationResult>>();
            for (int i = 0; i < 2; i++) {
                var actor = actor(i == 0 ? admin : secondAdmin, AccountRole.ADMIN);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("verification concurrency start timed out");
                    }
                    return verifications.verify(customer.value(), "kyc:case-race", actor);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var first = futures.get(0).get(30, TimeUnit.SECONDS);
            var second = futures.get(1).get(30, TimeUnit.SECONDS);
            assertTrue(first.changed() ^ second.changed());
            assertEquals(first.evidence().eventId(), second.evidence().eventId());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_verification_events WHERE account_id = ?",
                Integer.class, customer.value()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE action = 'ACCOUNT_VERIFIED' "
                + "AND object_reference = ?", Integer.class,
                jdbc.queryForObject("SELECT event_id FROM account_verification_events WHERE account_id = ?",
                        UUID.class, customer.value()).toString()));
    }

    @Test
    void auditFailureRollsBackVerificationStateAndEvidence() {
        var admin = account(AccountRole.ADMIN, "admin-rollback");
        var customer = account(AccountRole.CUSTOMER, "customer-rollback");
        jdbc.execute("""
                CREATE FUNCTION reject_account_verification_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'ACCOUNT_VERIFIED' THEN RAISE EXCEPTION 'injected verification audit failure'; END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER reject_account_verification_audit_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_account_verification_audit()");
        try {
            assertThrows(RuntimeException.class, () -> verifications.verify(customer.value(), "kyc:rollback",
                    actor(admin, AccountRole.ADMIN)));
            assertEquals(VerificationLevel.BASIC, accounts.findById(customer.value()).orElseThrow().verificationLevel());
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_verification_events WHERE account_id = ?",
                    Integer.class, customer.value()));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_account_verification_audit_trigger ON audit_log_entries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_account_verification_audit()");
        }
    }

    private AccountId account(AccountRole role, String label) {
        var id = new AccountId(UUID.randomUUID());
        var phone = "+201" + PHONE_SUFFIX.getAndIncrement();
        accounts.saveAndFlush(new AccountEntity(id, phone, label, role, VerificationLevel.BASIC));
        return id;
    }

    private static ActorContext.Authenticated actor(AccountId id, AccountRole role) {
        return new ActorContext.Authenticated(id, role, new CorrelationId(UUID.randomUUID()));
    }
}
