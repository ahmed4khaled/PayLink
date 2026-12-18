package com.paylink.paylink.fraud.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.LimitConfiguration;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.Update;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LimitConfigurationPersistenceIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final java.util.concurrent.atomic.AtomicInteger PHONE = new java.util.concurrent.atomic.AtomicInteger();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private LimitConfigurationPort limits;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Authenticated admin;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void resetConfigurationAndCreateAdminActor() {
        jdbc.update("UPDATE payment_limit_configuration SET version=1, basic_daily_limit=5000.00, "
                + "verified_daily_limit=30000.00, single_minimum=5.00, single_maximum=10000.00, "
                + "updated_at=CURRENT_TIMESTAMP WHERE configuration_id=1");
        var accountId = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, ?, 'ADMIN')",
                accountId, "+2010099" + String.format("%04d", PHONE.incrementAndGet()), "Limit Admin Test");
        admin = new Authenticated(new AccountId(accountId), AccountRole.ADMIN,
                new CorrelationId(UUID.randomUUID()));
    }

    @Test
    void readsBriefDefaultsAndUsesOneCoherentLockedSnapshotPerVerificationLevel() {
        var current = limits.current();
        assertEquals(1, current.version());
        assertEquals(money("5000.00"), current.forLevel(VerificationLevel.BASIC).dailyLimit());
        assertEquals(money("30000.00"), current.forLevel(VerificationLevel.VERIFIED).dailyLimit());
        assertEquals(money("5.00"), current.forLevel(VerificationLevel.BASIC).singleMinimum());
        assertEquals(money("10000.00"), current.forLevel(VerificationLevel.BASIC).singleMaximum());

        var basic = new TransactionTemplate(transactionManager).execute(status -> limits.limitsFor(VerificationLevel.BASIC));
        assertEquals(current.forLevel(VerificationLevel.BASIC), basic);
    }

    @Test
    void updateChangesPersistedSnapshotAndAuditsTheNewVersion() {
        var beforeAudit = auditCount();
        var changed = limits.update(update(1, "4500.00", "25000.00", "7.00", "9999.00"), admin);

        assertEquals(2, changed.version());
        assertEquals(changed, limits.current());
        var current = new TransactionTemplate(transactionManager).execute(
                status -> limits.limitsFor(VerificationLevel.BASIC));
        assertEquals(money("4500.00"), current.dailyLimit());
        assertEquals(1, auditCount() - beforeAudit);
        assertEquals("version:2", jdbc.queryForObject("SELECT object_reference FROM audit_log_entries "
                + "WHERE action='payment.limits.updated' AND actor_account_id=? ORDER BY occurred_at DESC LIMIT 1",
                String.class, admin.accountId().value()));
    }

    @Test
    void competingUpdatesWithTheSameExpectedVersionHaveOneWinner() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> concurrentUpdate(start, "4000.00"));
            var second = pool.submit(() -> concurrentUpdate(start, "3000.00"));
            start.countDown();
            var outcomes = java.util.List.of(first.get(), second.get());

            assertEquals(1, outcomes.stream().filter(LimitConfiguration.class::isInstance).count());
            assertEquals(1, outcomes.stream().filter(LimitConfigurationConflictException.class::isInstance).count());
            assertEquals(2, limits.current().version());
        }
    }

    @Test
    void staleOrNonAdminChangesAreRejectedWithoutAnAuditFact() {
        var beforeAudit = auditCount();
        assertThrows(LimitConfigurationConflictException.class,
                () -> limits.update(update(2, "4500.00", "25000.00", "5.00", "10000.00"), admin));
        var customer = new Authenticated(admin.accountId(), AccountRole.CUSTOMER, admin.correlationId());
        assertThrows(SecurityException.class,
                () -> limits.update(update(1, "4500.00", "25000.00", "5.00", "10000.00"), customer));
        assertEquals(beforeAudit, auditCount());
        assertEquals(1, limits.current().version());
    }

    @Test
    void requiredAuditFailureRollsBackTheConfigurationVersionAndValues() {
        jdbc.execute("""
                CREATE FUNCTION reject_payment_limit_audit() RETURNS trigger AS $$
                BEGIN
                    IF NEW.action = 'payment.limits.updated' THEN
                        RAISE EXCEPTION 'audit unavailable' USING ERRCODE = '23514';
                    END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER reject_payment_limit_audit BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_payment_limit_audit()");
        try {
            assertThrows(RuntimeException.class,
                    () -> limits.update(update(1, "4500.00", "25000.00", "5.00", "10000.00"), admin));
            assertEquals(1, limits.current().version());
            assertEquals(money("5000.00"), limits.current().basicDailyLimit());
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_payment_limit_audit ON audit_log_entries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_payment_limit_audit()");
        }
    }

    private Object concurrentUpdate(CountDownLatch start, String basicLimit)
            throws InterruptedException {
        start.await();
        try {
            return limits.update(update(1, basicLimit, "30000.00", "5.00", "10000.00"), admin);
        } catch (LimitConfigurationConflictException conflict) {
            return conflict;
        }
    }

    private int auditCount() {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE action='payment.limits.updated'",
                Integer.class);
    }

    private static Update update(long version, String basicDaily, String verifiedDaily, String minimum,
            String maximum) {
        return new Update(version, money(basicDaily), money(verifiedDaily), money(minimum), money(maximum));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
