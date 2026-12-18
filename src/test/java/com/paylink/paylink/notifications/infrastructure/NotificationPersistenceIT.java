package com.paylink.paylink.notifications.infrastructure;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.paylink.paylink.notifications.api.DeliveryPort.DeliveryResult;
import com.paylink.paylink.notifications.api.DeliveryPort.Disposition;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.notifications.application.NotificationService;
import com.paylink.paylink.notifications.application.NotificationReplayConflictException;
import com.paylink.paylink.notifications.application.NotificationTransactions;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "paylink.notifications.enabled-channels=SMS,PUSH",
        "paylink.notifications.retry-delay=PT0S",
        "paylink.notifications.poll-interval=PT1H"
})
@Import(NotificationPersistenceIT.TestClockConfiguration.class)
class NotificationPersistenceIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private NotificationService notifications;

    @Autowired
    private NotificationTransactions transactions;

    @Autowired
    private NotificationsProperties properties;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    private TransactionTemplate callerTransactions;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void clearRows() {
        clock.set(Instant.parse("2026-12-14T10:00:00Z"));
        callerTransactions = new TransactionTemplate(transactionManager);
        jdbc.update("DELETE FROM notification_delivery_attempts");
        jdbc.update("DELETE FROM notification_deliveries");
        jdbc.update("DELETE FROM payment_notification_outcomes");
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS, NotificationChannel.PUSH));
        properties.setMaxRetries(3);
        properties.setRetryDelay(Duration.ZERO);
        properties.setProcessingLease(Duration.ofMinutes(2));
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.DELIVERED);
    }

    @Test
    void persistsOutcomeAndDeliveryAttempt() {
        assertThat(notifications.recordOutcome(notice())).isEqualTo(2);
        assertThat(notifications.dispatchOne()).isTrue();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE delivery_state='SENT'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts WHERE result='DELIVERED'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(2);
    }

    @Test
    void databaseUniquenessDeduplicatesReplayWithDifferentEventIds() {
        var first = notice();
        var replay = new PaymentOutcomeEvent(UUID.randomUUID(), first.paymentId(), first.reference(),
                first.recipientAccountId(), first.outcome(), first.confirmedTotal(), first.safeResultCode(),
                first.occurredAt(), first.correlationId());

        assertThat(notifications.recordOutcome(first)).isEqualTo(2);
        assertThat(notifications.recordOutcome(replay)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(2);
    }

    @Test
    void databaseUniqueConstraintProtectsConcurrentDuplicateOutcomeCreation() throws Exception {
        var notice = notice();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> notifications.recordOutcome(notice));
            var second = executor.submit(() -> notifications.recordOutcome(notice));
            assertThat(first.get(10, SECONDS) + second.get(10, SECONDS)).isEqualTo(2);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(2);
    }

    @Test
    void replayWithChangedChannelsAddsOnlyMissingRowsAndPreservesExistingDeliveryState() {
        var event = notice();
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        assertThat(notifications.recordOutcome(event)).isEqualTo(1);
        assertThat(notifications.dispatchOne()).isTrue();

        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.PUSH, NotificationChannel.EMAIL));
        assertThat(notifications.recordOutcome(event)).isEqualTo(2);
        assertThat(notifications.recordOutcome(event)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries WHERE channel='SMS'",
                String.class)).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_deliveries WHERE channel='SMS'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void replayWithChangedImmutableMaterialIsReportedAndFirstContentIsPreserved() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        var original = notice();
        notifications.recordOutcome(original);
        var conflict = new PaymentOutcomeEvent(UUID.randomUUID(), original.paymentId(), original.reference(),
                new AccountId(UUID.randomUUID()), original.outcome(), original.confirmedTotal(),
                original.safeResultCode(), original.occurredAt(), original.correlationId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> notifications.recordOutcome(conflict))
                .isInstanceOf(NotificationReplayConflictException.class);
        assertThat(jdbc.queryForObject("SELECT recipient_account_id FROM notification_deliveries",
                UUID.class)).isEqualTo(original.recipientAccountId().value());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(1);
    }

    @Test
    void contradictorySuccessAndFailureForSamePaymentAreRejected() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        var original = notice();
        notifications.recordOutcome(original);
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.PUSH));
        var contradiction = new PaymentOutcomeEvent(UUID.randomUUID(), original.paymentId(), original.reference(),
                original.recipientAccountId(), PaymentOutcomeEvent.Outcome.FAILURE, original.confirmedTotal(),
                Optional.empty(), original.occurredAt(), original.correlationId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> notifications.recordOutcome(contradiction))
                .isInstanceOf(NotificationReplayConflictException.class)
                .hasMessageContaining("Contradictory");
        assertThat(jdbc.queryForObject("SELECT outcome FROM notification_deliveries", String.class))
                .isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(1);
    }

    @Test
    void unrelatedDatabaseConstraintFailureIsNotMisclassifiedAsDuplicate() {
        jdbc.execute("""
                CREATE FUNCTION reject_notification_insert_for_test() RETURNS trigger AS $$
                BEGIN
                    RAISE EXCEPTION 'forced notification constraint failure' USING ERRCODE = '23514';
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER reject_notification_insert_for_test BEFORE INSERT ON notification_deliveries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_notification_insert_for_test()");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> notifications.recordOutcome(notice()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                    .hasMessageContaining("forced notification constraint failure");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_notification_insert_for_test ON notification_deliveries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_notification_insert_for_test()");
        }
    }

    @Test
    void concurrentWorkersCannotClaimTheSameNotificationAtOnce() throws Exception {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        notifications.recordOutcome(notice());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(transactions::claimNext);
            var second = executor.submit(transactions::claimNext);
            var claims = java.util.Arrays.asList(first.get(10, SECONDS), second.get(10, SECONDS));
            assertThat(claims.stream().filter(java.util.Objects::nonNull)).hasSize(1);
        }
    }

    @Test
    void expiredLeaseIsRecoveredAndOldWorkerIsFenced() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        notifications.recordOutcome(notice());
        var abandoned = transactions.claimNext();
        expire(abandoned);

        var recovered = transactions.claimNext();
        assertThat(recovered.attemptNumber()).isEqualTo(2);
        assertThat(recovered.leaseToken()).isNotEqualTo(abandoned.leaseToken());
        assertThat(transactions.complete(abandoned, new DeliveryResult(Disposition.DELIVERED, null))).isFalse();
        assertThat(transactions.complete(recovered, new DeliveryResult(Disposition.DELIVERED, null))).isTrue();
        assertThat(jdbc.queryForObject("SELECT result FROM notification_delivery_attempts "
                + "WHERE notification_id=? AND attempt_number=1", String.class, abandoned.notificationId()))
                .isEqualTo("UNCERTAIN");
    }

    @Test
    void repeatedLeaseExpirationExhaustsFourthAttemptWithoutCreatingFifth() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setMaxRetries(3);
        notifications.recordOutcome(notice());

        NotificationTransactions.Claim claim = null;
        for (int number = 1; number <= 4; number++) {
            claim = transactions.claimNext();
            assertThat(claim.attemptNumber()).isEqualTo(number);
            expire(claim);
        }

        assertThat(transactions.claimNext()).isNull();
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_deliveries", Integer.class))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(4);
        assertThat(jdbc.queryForList("SELECT result FROM notification_delivery_attempts ORDER BY attempt_number",
                String.class)).containsExactly("UNCERTAIN", "UNCERTAIN", "UNCERTAIN", "UNCERTAIN");
        assertThat(jdbc.queryForObject("SELECT lease_token IS NULL AND lease_until IS NULL "
                + "FROM notification_deliveries", Boolean.class)).isTrue();
    }

    @Test
    void zeroRetriesAllowsOneAttemptAndNoRetry() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setMaxRetries(0);
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.RETRYABLE_FAILURE);
        notifications.recordOutcome(notice());

        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(notifications.dispatchOne()).isFalse();
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void loweredCurrentRetryBudgetTerminalizesPendingRowsAndDoesNotBlockOtherWork() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setMaxRetries(3);
        var exhaustedEvent = notice();
        notifications.recordOutcome(exhaustedEvent);
        for (int number = 1; number <= 3; number++) {
            var claim = transactions.claimNext();
            assertThat(transactions.complete(claim,
                    new DeliveryResult(Disposition.RETRYABLE_FAILURE, "TEMPORARY"))).isTrue();
        }
        var finalClaim = transactions.claimNext();
        assertThat(finalClaim.attemptNumber()).isEqualTo(4);
        expire(finalClaim);

        clock.advance(Duration.ofMillis(1));
        var nextEvent = notice();
        notifications.recordOutcome(nextEvent);
        properties.setMaxRetries(0);
        var nextClaim = transactions.claimNext();

        assertThat(nextClaim.paymentReference()).isEqualTo(nextEvent.reference().value());
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries WHERE payment_id = ?",
                String.class, exhaustedEvent.paymentId().value())).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_deliveries WHERE payment_id = ?",
                Integer.class, exhaustedEvent.paymentId().value())).isEqualTo(4);
    }

    @Test
    void staleCompletionWaitsForLeaseRecoveryAndCannotOverwriteItsResult() throws Exception {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        notifications.recordOutcome(notice());
        var oldClaim = transactions.claimNext();
        expire(oldClaim);
        jdbc.execute("CREATE TABLE notification_fencing_gate (gate_id integer PRIMARY KEY)");
        jdbc.update("INSERT INTO notification_fencing_gate (gate_id) VALUES (1)");
        jdbc.execute("""
                CREATE FUNCTION wait_notification_recovery_test() RETURNS trigger AS $$
                BEGIN
                    IF OLD.delivery_state = 'PROCESSING' AND NEW.delivery_state = 'PROCESSING'
                            AND OLD.lease_token IS DISTINCT FROM NEW.lease_token THEN
                        PERFORM gate_id FROM notification_fencing_gate WHERE gate_id = 1 FOR UPDATE;
                    END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER wait_notification_recovery_test BEFORE UPDATE ON notification_deliveries "
                + "FOR EACH ROW EXECUTE FUNCTION wait_notification_recovery_test()");
        var recoveryStarted = new CountDownLatch(1);
        var completionStarted = new CountDownLatch(1);
        try (var gateConnection = dataSource.getConnection();
                var executor = Executors.newFixedThreadPool(2)) {
            gateConnection.setAutoCommit(false);
            try (var gateStatement = gateConnection.createStatement()) {
                gateStatement.executeQuery("SELECT gate_id FROM notification_fencing_gate WHERE gate_id=1 FOR UPDATE")
                        .close();
            }
            var recovery = executor.submit(() -> {
                recoveryStarted.countDown();
                return transactions.claimNext();
            });
            assertThat(recoveryStarted.await(5, SECONDS)).isTrue();
            awaitNotificationLockWaits(1);
            var staleCompletion = executor.submit(() -> {
                completionStarted.countDown();
                return transactions.complete(oldClaim, new DeliveryResult(Disposition.DELIVERED, null));
            });
            assertThat(completionStarted.await(5, SECONDS)).isTrue();
            awaitNotificationLockWaits(2);
            gateConnection.commit();

            var recoveredClaim = recovery.get(10, SECONDS);
            assertThat(recoveredClaim.attemptNumber()).isEqualTo(2);
            assertThat(staleCompletion.get(10, SECONDS)).isFalse();
            assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                    .isEqualTo("PROCESSING");
            assertThat(jdbc.queryForObject("SELECT lease_token FROM notification_deliveries", UUID.class))
                    .isEqualTo(recoveredClaim.leaseToken());
            assertThat(jdbc.queryForList("SELECT result FROM notification_delivery_attempts ORDER BY attempt_number",
                    String.class)).containsExactly("UNCERTAIN", null);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS wait_notification_recovery_test ON notification_deliveries");
            jdbc.execute("DROP FUNCTION IF EXISTS wait_notification_recovery_test()");
            jdbc.execute("DROP TABLE IF EXISTS notification_fencing_gate");
        }
    }

    @Test
    void missingClaimAttemptHistoryFailsAtomically() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        notifications.recordOutcome(notice());
        var claim = transactions.claimNext();
        jdbc.update("DELETE FROM notification_delivery_attempts WHERE notification_id=? AND attempt_number=?",
                claim.notificationId(), claim.attemptNumber());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> transactions.complete(claim,
                new DeliveryResult(Disposition.DELIVERED, null))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                .isEqualTo("PROCESSING");
    }

    @Test
    void retryableFailureIsScheduledAndExhaustedAfterThreeAdditionalRetries() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.RETRYABLE_FAILURE);
        notifications.recordOutcome(notice());

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThat(notifications.dispatchOne()).isTrue();
        }
        assertThat(notifications.dispatchOne()).isFalse();
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(4);
    }

    @Test
    void persistedRetryIsNotEligibleBeforeDelayAndIsEligibleAtDueTime() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setMaxRetries(1);
        properties.setRetryDelay(Duration.ofSeconds(10));
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.RETRYABLE_FAILURE);
        notifications.recordOutcome(notice());

        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(jdbc.queryForObject("SELECT next_attempt_at FROM notification_deliveries", java.sql.Timestamp.class)
                .toInstant()).isEqualTo(clock.instant().plusSeconds(10));
        assertThat(notifications.dispatchOne()).isFalse();

        clock.advance(Duration.ofSeconds(10));
        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification_deliveries", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void uncertainDeliveryExhaustionIsTerminalAndSentRowsAreNeverRetried() {
        properties.setEnabledChannels(java.util.Set.of(NotificationChannel.SMS));
        properties.setMaxRetries(1);
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.UNCERTAIN);
        notifications.recordOutcome(notice());
        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(notifications.dispatchOne()).isFalse();
        assertThat(jdbc.queryForList("SELECT result FROM notification_delivery_attempts ORDER BY attempt_number",
                String.class)).containsExactly("UNCERTAIN", "UNCERTAIN");
        assertThat(jdbc.queryForObject("SELECT delivery_state FROM notification_deliveries", String.class))
                .isEqualTo("FAILED");

        jdbc.update("DELETE FROM notification_delivery_attempts");
        jdbc.update("DELETE FROM notification_deliveries");
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.DELIVERED);
        notifications.recordOutcome(notice());
        assertThat(notifications.dispatchOne()).isTrue();
        assertThat(notifications.dispatchOne()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void permanentFailureStopsAndChannelsPersistIndependently() {
        notifications.recordOutcome(notice());
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.PERMANENT_FAILURE);
        assertThat(notifications.dispatchOne()).isTrue();
        properties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.DELIVERED);
        assertThat(notifications.dispatchOne()).isTrue();

        assertThat(jdbc.queryForList("SELECT delivery_state FROM notification_deliveries", String.class))
                .containsExactlyInAnyOrder("FAILED", "SENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_delivery_attempts", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void rolledBackOutcomeEventCreatesNoNotificationAndCommittedEventIsRecorded() {
        var event = notice();
        callerTransactions.executeWithoutResult(status -> {
            events.publishEvent(event);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isZero();

        callerTransactions.executeWithoutResult(status -> events.publishEvent(notice()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isEqualTo(2);
    }

    @Test
    void publicationOutsideActiveFinancialTransactionIsUnsupportedAndDoesNotRunListener() {
        events.publishEvent(notice());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_notification_outcomes", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isZero();
    }

    @Test
    void notificationPersistenceFailureRollsBackCallerAndNotificationDataTogether() {
        jdbc.execute("CREATE TABLE caller_commit_probe (probe_id uuid PRIMARY KEY)");
        jdbc.execute("""
                CREATE FUNCTION reject_notification_insert_for_commit_test() RETURNS trigger AS $$
                BEGIN
                    RAISE EXCEPTION 'notification storage unavailable' USING ERRCODE = '23514';
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER reject_notification_insert_for_commit_test BEFORE INSERT "
                + "ON notification_deliveries FOR EACH ROW EXECUTE FUNCTION "
                + "reject_notification_insert_for_commit_test()");
        var probe = UUID.randomUUID();
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> callerTransactions.executeWithoutResult(status -> {
                jdbc.update("INSERT INTO caller_commit_probe (probe_id) VALUES (?)", probe);
                events.publishEvent(notice());
            })).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM caller_commit_probe WHERE probe_id=?",
                    Integer.class, probe)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_notification_outcomes", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries", Integer.class)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_notification_insert_for_commit_test "
                    + "ON notification_deliveries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_notification_insert_for_commit_test()");
            jdbc.execute("DROP TABLE IF EXISTS caller_commit_probe");
        }
    }

    private static PaymentOutcomeEvent notice() {
        return new PaymentOutcomeEvent(UUID.randomUUID(), new PaymentId(UUID.randomUUID()),
                new PaymentReference("PAY-" + UUID.randomUUID()), new AccountId(UUID.randomUUID()),
                PaymentOutcomeEvent.Outcome.SUCCESS,
                new Money(new BigDecimal("102.50"), Currency.getInstance("EGP")), Optional.empty(),
                Instant.parse("2026-12-14T10:00:00Z"), new CorrelationId(UUID.randomUUID()));
    }

    private void expire(NotificationTransactions.Claim claim) {
        jdbc.update("UPDATE notification_deliveries SET lease_until=? WHERE notification_id=?",
                java.sql.Timestamp.from(clock.instant().minusNanos(1)), claim.notificationId());
    }

    private void awaitNotificationLockWaits(int expected) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            var waiting = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                      AND query ILIKE '%notification_deliveries%'
                    """, Integer.class);
            if (waiting >= expected) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("Expected " + expected + " notification row-lock waiters");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfiguration {
        @Bean
        @Primary
        MutableClock notificationTestClock() {
            return new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant initial) {
            now = new AtomicReference<>(initial);
        }

        void set(Instant value) { now.set(value); }
        void advance(Duration duration) { now.updateAndGet(value -> value.plus(duration)); }
        @Override public Instant instant() { return now.get(); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return new MutableClock(now.get()); }
    }
}
