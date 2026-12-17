package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort;
import com.paylink.paylink.accounts.api.AccountVelocityBlockPort.VelocityBlockCommand;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountEntity;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountRepository;
import com.paylink.paylink.wallet.infrastructure.WalletEntity;
import com.paylink.paylink.wallet.infrastructure.WalletRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaymentAdmissionIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE = new AtomicInteger(7200);
    private static final Map<String, String> SUBSCRIBER = Map.of("meter", "0004321");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private PaymentAdmissionService admission;
    @Autowired private WalletPort wallet;
    @Autowired private AccountRepository accounts;
    @Autowired private WalletRepository wallets;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private PaymentQuoteRepository quotes;
    @Autowired private PaymentRepository payments;
    @Autowired private PaymentStatusHistoryRepository history;
    @Autowired private DailyExposureService exposure;
    @Autowired private FraudPort fraud;
    @Autowired private AccountVelocityBlockPort velocityBlocks;
    @Autowired private AuditPort audit;
    @Autowired private MutableClock testClock;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entities;
    @Autowired private PlatformTransactionManager transactionManager;

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        MutableClock admissionTestClock() {
            return new MutableClock();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant = new AtomicReference<>(Instant.now());

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new UnsupportedOperationException("Admission test clock is UTC");
            }
            return this;
        }

        @Override
        public Instant instant() {
            return instant.get();
        }

        void setInstant(Instant value) {
            instant.set(value.truncatedTo(ChronoUnit.MICROS));
        }
    }

    @BeforeEach
    void alignClockWithDatabase() {
        testClock.setInstant(Instant.now().minusSeconds(30));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void customerAdmissionIsProxiedAtomicAndCreatesExactlyOneWalletHold() {
        assertTrue(AopUtils.isAopProxy(admission));
        var fixture = fixture(AccountRole.CUSTOMER, "100.00");
        var beforeAudit = count("SELECT count(*) FROM audit_log_entries");

        var result = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "customer-once"), fixture.actor());

        assertEquals(PayDisposition.CREATED, result.disposition());
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, result.payment().state());
        assertEquals(money("100.00"), result.payment().total());
        var balance = wallet.balance(fixture.walletId());
        assertEquals(money("0.00"), balance.available());
        assertEquals(money("100.00"), balance.held());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "customer-once"));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'HOLD'",
                UUID.fromString(result.payment().reference().value().substring(4))));
        var holdMovementQuery = "SELECT movement_id FROM financial_movements WHERE kind='HOLD' AND payment_id=?";
        assertEquals(3, count("SELECT count(*) FROM ledger_entries WHERE movement_id IN (" + holdMovementQuery + ")",
                UUID.fromString(result.payment().reference().value().substring(4))));
        assertEquals(0, jdbc.queryForObject("SELECT sum(signed_amount) FROM ledger_entries WHERE movement_id IN ("
                + holdMovementQuery + ")", BigDecimal.class,
                UUID.fromString(result.payment().reference().value().substring(4))).compareTo(BigDecimal.ZERO));
        var stored = payments.findByPayerAccountIdAndIdempotencyKey(fixture.accountId().value(), "customer-once")
                .orElseThrow();
        var entries = history.findByIdPaymentIdOrderByIdSequenceNoAsc(stored.id());
        assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD),
                entries.stream().map(PaymentStatusHistoryEntity::toStatus).toList());
        assertEquals(beforeAudit + 2, count("SELECT count(*) FROM audit_log_entries"));
        assertEquals(0, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", stored.id()));
        assertEquals(0, count("SELECT count(*) FROM notification_deliveries WHERE payment_reference = ?",
                stored.publicReference()));
    }

    @Test
    void agentAdmissionAndReplayPreserveSingleHoldAndAttempt() {
        var fixture = fixture(AccountRole.AGENT, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "agent-once");

        var created = admission.admit(command, fixture.actor());
        var replay = admission.admit(command, fixture.actor());

        assertEquals(PayDisposition.CREATED, created.disposition());
        assertEquals(PayDisposition.REPLAYED, replay.disposition());
        assertEquals(created.payment().reference(), replay.payment().reference());
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "agent-once"));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'HOLD'",
                UUID.fromString(created.payment().reference().value().substring(4))));
    }

    @Test
    void matchingReplaySurvivesQuoteExpiryAndActivePayerBlock() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "replay-expired-blocked");
        var created = admission.admit(command, fixture.actor());
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(6)));
        addActiveVelocityBlock(fixture);

        var replay = admission.admit(command, fixture.actor());

        assertEquals(PayDisposition.CREATED, created.disposition());
        assertEquals(PayDisposition.REPLAYED, replay.disposition());
        assertEquals(created.payment(), replay.payment());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), command.idempotencyKey()));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
    }

    @Test
    void replayOfRejectedPaymentHasNoAdditionalAdmissionOrFinancialEffects() {
        var fixture = fixture(AccountRole.CUSTOMER, "25.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "rejected-replay");
        var rejected = admission.admit(command, fixture.actor());
        var historyCount = count("SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
                paymentId(rejected));
        var auditCount = count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value());

        var replay = admission.admit(command, fixture.actor());

        assertEquals(PayDisposition.REPLAYED, replay.disposition());
        assertEquals(PaymentUseCases.PaymentState.REJECTED, replay.payment().state());
        assertEquals(historyCount, count("SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
                paymentId(replay)));
        assertEquals(auditCount, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
    }

    @Test
    void replayOfCompletedPaymentPreservesIdentityAndExposesOnlyReceiptAndSafeResult() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "completed-replay");
        var created = admission.admit(command, fixture.actor());
        var id = paymentId(created);
        advancePaymentToCompleted(fixture, id);
        var beforeReplay = admissionEffects(fixture, command.idempotencyKey(), id);

        var replay = admission.admit(command, fixture.actor());

        assertEquals(PayDisposition.REPLAYED, replay.disposition());
        assertEquals(created.payment().reference(), replay.payment().reference());
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, replay.payment().state());
        assertEquals(Optional.empty(), replay.payment().resultCode());
        assertEquals(Optional.of("SAFE-RECEIPT-42"), replay.payment().receiptReference());
        assertEquals(PaymentStatus.COMPLETED, payments.findById(id).orElseThrow().status());
        assertEquals(beforeReplay, admissionEffects(fixture, command.idempotencyKey(), id));
    }

    @Test
    void replayOfUnknownPaymentPreservesIdentityAndSuppressesInternalResultAndReceipt() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "unknown-replay");
        var created = admission.admit(command, fixture.actor());
        var id = paymentId(created);
        advancePaymentToUnknown(id);
        var beforeReplay = admissionEffects(fixture, command.idempotencyKey(), id);

        var replay = admission.admit(command, fixture.actor());

        assertEquals(PayDisposition.REPLAYED, replay.disposition());
        assertEquals(created.payment().reference(), replay.payment().reference());
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, replay.payment().state());
        assertEquals(Optional.empty(), replay.payment().resultCode());
        assertEquals(Optional.empty(), replay.payment().receiptReference());
        assertEquals(PaymentStatus.UNKNOWN, payments.findById(id).orElseThrow().status());
        assertEquals(beforeReplay, admissionEffects(fixture, command.idempotencyKey(), id));
    }

    @Test
    void idempotencyIsScopedByPayerAndDiscriminatedByQuote() {
        var first = fixture(AccountRole.CUSTOMER, "200.00");
        var secondQuote = saveQuote(first, "80.00", "0.00", testClock.instant().minusSeconds(1),
                testClock.instant().plusSeconds(300));
        var firstCommand = new PayCommand(new QuoteId(first.quoteId()), "same-payer-key");
        var created = admission.admit(firstCommand, first.actor());
        var beforeAudit = count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                first.accountId().value());

        var conflict = assertThrows(PaymentFailure.class,
                () -> admission.admit(new PayCommand(new QuoteId(secondQuote), "same-payer-key"), first.actor()));
        assertEquals(PaymentUseCases.Error.IDEMPOTENCY_CONFLICT, conflict.error());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ?", first.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                first.accountId().value()));
        assertEquals(beforeAudit, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                first.accountId().value()));

        var second = fixture(AccountRole.CUSTOMER, "200.00");
        var otherPayer = admission.admit(new PayCommand(new QuoteId(second.quoteId()), "same-payer-key"), second.actor());
        assertEquals(PayDisposition.CREATED, created.disposition());
        assertEquals(PayDisposition.CREATED, otherPayer.disposition());
        assertNotEquals(created.payment().reference(), otherPayer.payment().reference());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                first.accountId().value(), "same-payer-key"));
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                second.accountId().value(), "same-payer-key"));
    }

    @Test
    void missingForeignExpiredAndUnauthorizedRequestsHaveNoAdmissionSideEffects() {
        var payer = fixture(AccountRole.CUSTOMER, "200.00");
        var foreign = fixture(AccountRole.CUSTOMER, "200.00");
        var auditBefore = count("SELECT count(*) FROM audit_log_entries");
        var attemptBefore = count("SELECT count(*) FROM payment_attempts");

        assertPaymentFailure(PaymentUseCases.Error.NOT_FOUND,
                () -> admission.admit(new PayCommand(new QuoteId(UUID.randomUUID()), "missing-quote"), payer.actor()));
        assertPaymentFailure(PaymentUseCases.Error.NOT_FOUND,
                () -> admission.admit(new PayCommand(new QuoteId(foreign.quoteId()), "foreign-quote"), payer.actor()));

        var expired = fixture(AccountRole.CUSTOMER, "200.00");
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(6)));
        assertPaymentFailure(PaymentUseCases.Error.QUOTE_EXPIRED,
                () -> admission.admit(new PayCommand(new QuoteId(expired.quoteId()), "expired-quote"), expired.actor()));
        assertPaymentFailure(PaymentUseCases.Error.FORBIDDEN,
                () -> admission.admit(new PayCommand(new QuoteId(payer.quoteId()), "system-actor"),
                        new SystemActor("test", new CorrelationId(UUID.randomUUID()))));

        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id IN (?, ?) ",
                payer.accountId().value(), foreign.accountId().value()));
        assertEquals(attemptBefore, count("SELECT count(*) FROM payment_attempts"));
        assertEquals(auditBefore, count("SELECT count(*) FROM audit_log_entries"));
        assertEquals(money("200.00"), wallet.balance(payer.walletId()).available());
        assertEquals(money("200.00"), wallet.balance(foreign.walletId()).available());
        assertEquals(money("200.00"), wallet.balance(expired.walletId()).available());
    }

    @Test
    void paymentInsertionFailureRollsBackBeforeAttemptPersistence() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var historyBefore = count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value());
        jdbc.execute("CREATE FUNCTION reject_initial_admission_history() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.sequence_no = 1 THEN RAISE EXCEPTION 'initial history rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_initial_admission_history_trigger BEFORE INSERT ON payment_status_history "
                + "FOR EACH ROW EXECUTE FUNCTION reject_initial_admission_history()");

        try {
            assertThrows(RuntimeException.class, () -> admit(fixture, "initial-history-fail"));
        } finally {
            jdbc.execute("DROP TRIGGER reject_initial_admission_history_trigger ON payment_status_history");
            jdbc.execute("DROP FUNCTION reject_initial_admission_history()");
        }
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "initial-history-fail"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value()));
        assertEquals(historyBefore, count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value()));
        assertEquals(money("200.00"), wallet.balance(fixture.walletId()).available());
    }

    @Test
    void failureAfterAttemptPersistenceRollsBackFinancialAndAdmissionRows() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var before = wallet.balance(fixture.walletId());
        var movementsBefore = count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value());
        var entriesBefore = count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value());
        jdbc.execute("CREATE FUNCTION reject_hold_movement() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.kind = 'HOLD' THEN RAISE EXCEPTION 'hold movement rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_hold_movement_trigger BEFORE INSERT ON financial_movements "
                + "FOR EACH ROW EXECUTE FUNCTION reject_hold_movement()");

        try {
            assertThrows(RuntimeException.class, () -> admit(fixture, "hold-movement-fail"));
        } finally {
            jdbc.execute("DROP TRIGGER reject_hold_movement_trigger ON financial_movements");
            jdbc.execute("DROP FUNCTION reject_hold_movement()");
        }
        assertEquals(before, wallet.balance(fixture.walletId()));
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "hold-movement-fail"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(movementsBefore, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value()));
        assertEquals(entriesBefore, count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value()));
        assertEquals(0, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value()));
    }

    @Test
    void paymentAuditFailureAfterVelocityBlockRollsBackBlockAttemptAndPayment() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        for (int index = 0; index < 5; index++) {
            seedQualifyingAttempt(fixture, testClock.instant().minusSeconds(5 - index), "rollback-velocity-" + index);
        }
        var attemptsBefore = count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value());
        var accountAuditsBefore = count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value());
        var movementBefore = count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value());
        var ledgerBefore = count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value());
        var historyBefore = count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value());
        installAuditFailure();

        try {
            assertThrows(RuntimeException.class, () -> admit(fixture, "block-persistence-fail"));
        } finally {
            removeAuditFailure();
        }
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "block-persistence-fail"));
        assertEquals(attemptsBefore, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM account_blocks WHERE account_id = ? AND kind = 'VELOCITY'",
                fixture.accountId().value()));
        assertEquals(accountAuditsBefore, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value()));
        assertEquals(movementBefore, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value()));
        assertEquals(ledgerBefore, count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value()));
        assertEquals(historyBefore, count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value()));
        assertEquals(money("200.00"), wallet.balance(fixture.walletId()).available());
    }

    @Test
    void concurrentMatchingRequestsCreateOneIdentityAttemptAndHold() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "concurrent-same-key");

        var results = concurrently(fixture, List.of(command, command));

        assertEquals(1, results.stream().filter(result -> result.disposition() == PayDisposition.CREATED).count());
        assertEquals(1, results.stream().filter(result -> result.disposition() == PayDisposition.REPLAYED).count());
        assertEquals(results.getFirst().payment().reference(), results.getLast().payment().reference());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), command.idempotencyKey()));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
    }

    @Test
    void concurrentDifferentKeysCannotOverspendWalletFunds() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "150.00");
        var secondQuote = saveQuote(fixture, "97.50", "2.50", testClock.instant().minusSeconds(1),
                testClock.instant().plusSeconds(300));
        var results = concurrently(fixture, List.of(
                new PayCommand(new QuoteId(fixture.quoteId()), "funds-race-a"),
                new PayCommand(new QuoteId(secondQuote), "funds-race-b")));

        assertEquals(1, results.stream().filter(result -> result.payment().state()
                == PaymentUseCases.PaymentState.FUNDS_HELD).count());
        assertEquals(1, results.stream().filter(result -> result.payment().state()
                == PaymentUseCases.PaymentState.REJECTED).count());
        assertTrue(results.stream().anyMatch(result -> result.payment().resultCode()
                .equals(Optional.of("INSUFFICIENT_FUNDS"))));
        assertEquals(money("50.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(2, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
    }

    @Test
    void concurrentDifferentKeysCannotExceedRemainingDailyExposure() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "5100.00");
        seedAcceptedExposure(fixture, "4899.99", "0.01", testClock.instant().minusSeconds(20), "daily-race-prior");
        var secondQuote = saveQuote(fixture, "97.50", "2.50", testClock.instant().minusSeconds(1),
                testClock.instant().plusSeconds(300));

        var results = concurrently(fixture, List.of(
                new PayCommand(new QuoteId(fixture.quoteId()), "daily-race-a"),
                new PayCommand(new QuoteId(secondQuote), "daily-race-b")));

        assertEquals(1, results.stream().filter(result -> result.payment().state()
                == PaymentUseCases.PaymentState.FUNDS_HELD).count());
        assertEquals(1, results.stream().filter(result -> result.payment().state()
                == PaymentUseCases.PaymentState.REJECTED).count());
        assertTrue(results.stream().anyMatch(result -> result.payment().resultCode()
                .equals(Optional.of("DAILY_LIMIT_EXCEEDED"))));
        assertEquals(money("5000.00"), totalExposure(fixture));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("5000.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(2, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(2, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
    }

    @Test
    void concurrentAttemptsSerializeVelocityThresholdAndBlockFurtherAdmission() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "1000.00");
        for (int index = 0; index < 4; index++) {
            seedQualifyingAttempt(fixture, testClock.instant().minusSeconds(5 - index), "concurrent-velocity-" + index);
        }
        var secondQuote = saveQuote(fixture, "97.50", "2.50", testClock.instant().minusSeconds(1),
                testClock.instant().plusSeconds(300));

        var results = concurrently(fixture, List.of(
                new PayCommand(new QuoteId(fixture.quoteId()), "velocity-race-a"),
                new PayCommand(new QuoteId(secondQuote), "velocity-race-b")));

        assertEquals(1, results.stream().filter(result -> result.payment().state()
                == PaymentUseCases.PaymentState.FUNDS_HELD).count());
        assertEquals(1, results.stream().filter(result -> result.payment().resultCode()
                .equals(Optional.of("VELOCITY_LIMIT_EXCEEDED"))).count());
        assertEquals(6, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM account_blocks WHERE account_id = ? AND kind = 'VELOCITY'",
                fixture.accountId().value()));
        var expiresAt = jdbc.queryForObject("SELECT expires_at FROM account_blocks WHERE account_id = ? "
                + "AND kind = 'VELOCITY'", java.sql.Timestamp.class, fixture.accountId().value()).toInstant();
        assertEquals(testClock.instant().plus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MICROS), expiresAt);

        var attemptCount = count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value());
        var blocked = assertThrows(PaymentFailure.class, () -> admit(fixture, "after-velocity-block"));
        assertEquals(PaymentUseCases.Error.ACCOUNT_BLOCKED, blocked.error());
        assertEquals(attemptCount, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(2, count("SELECT count(*) FROM payments WHERE payer_account_id = ? "
                + "AND idempotency_key IN ('velocity-race-a', 'velocity-race-b')", fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
    }

    @Test
    void insufficientFundsPersistsRejectionWithoutWalletMovement() {
        var fixture = fixture(AccountRole.CUSTOMER, "25.00");
        var result = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "insufficient"), fixture.actor());

        assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
        assertEquals(java.util.Optional.of("INSUFFICIENT_FUNDS"), result.payment().resultCode());
        assertEquals(money("25.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ?",
                UUID.fromString(result.payment().reference().value().substring(4))));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
    }

    @Test
    void fraudAppliesPrincipalBoundsAndAcceptsBothInclusiveEdges() {
        var below = fixture(AccountRole.CUSTOMER, "100.00", VerificationLevel.BASIC, "4.99", "0.01");
        var belowResult = admit(below, "below-minimum");
        assertRejected(below, belowResult, "PAYMENT_BELOW_MINIMUM");
        assertEquals(money("100.00"), wallet.balance(below.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(below.walletId()).held());

        var above = fixture(AccountRole.CUSTOMER, "15000.00", VerificationLevel.VERIFIED,
                "10000.01", "0.00");
        var aboveResult = admit(above, "above-maximum");
        assertRejected(above, aboveResult, "PAYMENT_ABOVE_MAXIMUM");
        assertEquals(money("15000.00"), wallet.balance(above.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(above.walletId()).held());

        var minimum = fixture(AccountRole.CUSTOMER, "100.00", VerificationLevel.BASIC, "5.00", "0.01");
        var minimumResult = admit(minimum, "inclusive-minimum");
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, minimumResult.payment().state());

        var maximum = fixture(AccountRole.CUSTOMER, "15000.00", VerificationLevel.VERIFIED,
                "10000.00", "0.01");
        var maximumResult = admit(maximum, "inclusive-maximum");
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, maximumResult.payment().state());
    }

    @Test
    void dailyExposureUsesPrincipalPlusFeeAndConfiguredBasicAndVerifiedLimits() {
        var basic = fixture(AccountRole.CUSTOMER, "6000.00", VerificationLevel.BASIC, "97.50", "2.50");
        seedAcceptedExposure(basic, "4899.99", "0.01", testClock.instant().minusSeconds(10), "basic-prior");
        var exactBasic = admit(basic, "basic-exact-limit");
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, exactBasic.payment().state());
        assertEquals(money("1000.00"), wallet.balance(basic.walletId()).available());
        assertEquals(money("5000.00"), totalExposure(basic));

        var basicOver = fixture(AccountRole.CUSTOMER, "6000.00", VerificationLevel.BASIC,
                "97.50", "2.50");
        seedAcceptedExposure(basicOver, "4900.99", "0.01", testClock.instant().minusSeconds(10), "basic-over");
        var basicRejected = admit(basicOver, "basic-over-limit");
        assertRejected(basicOver, basicRejected, "DAILY_LIMIT_EXCEEDED");
        assertEquals(money("4901.00"), wallet.balance(basicOver.walletId()).held());

        var verified = fixture(AccountRole.CUSTOMER, "30100.00", VerificationLevel.VERIFIED,
                "97.50", "2.50");
        seedAcceptedExposure(verified, "9999.99", "0.01", testClock.instant().minusSeconds(20), "verified-a");
        seedAcceptedExposure(verified, "9999.99", "0.01", testClock.instant().minusSeconds(19), "verified-b");
        seedAcceptedExposure(verified, "9899.99", "0.01", testClock.instant().minusSeconds(18), "verified-c");
        var exactVerified = admit(verified, "verified-exact-limit");
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, exactVerified.payment().state());
        assertEquals(money("30000.00"), totalExposure(verified));

        var verifiedOver = fixture(AccountRole.CUSTOMER, "30100.00", VerificationLevel.VERIFIED,
                "97.50", "2.50");
        seedAcceptedExposure(verifiedOver, "9999.99", "0.01", testClock.instant().minusSeconds(20), "verified-over-a");
        seedAcceptedExposure(verifiedOver, "9999.99", "0.01", testClock.instant().minusSeconds(19), "verified-over-b");
        seedAcceptedExposure(verifiedOver, "9900.99", "0.01", testClock.instant().minusSeconds(18), "verified-over-c");
        var verifiedRejected = admit(verifiedOver, "verified-over-limit");
        assertRejected(verifiedOver, verifiedRejected, "DAILY_LIMIT_EXCEEDED");
        assertEquals(money("29901.00"), wallet.balance(verifiedOver.walletId()).held());
    }

    @Test
    void exposureUsesCairoBusinessDateAcrossUtcMidnightAndExcludesPriorCairoDate() {
        var cairoNow = Instant.parse("2026-12-17T00:30:00Z");
        testClock.setInstant(cairoNow);
        var fixture = fixture(AccountRole.CUSTOMER, "20000.00", VerificationLevel.BASIC,
                "97.50", "2.50");
        seedAcceptedExposure(fixture, "4900.99", "0.01", Instant.parse("2026-12-16T23:15:00Z"),
                "inside-cairo-day");
        seedAcceptedExposure(fixture, "9999.99", "0.01", Instant.parse("2026-12-16T21:59:59Z"),
                "before-cairo-day");

        var result = admit(fixture, "cairo-day-limit");

        assertRejected(fixture, result, "DAILY_LIMIT_EXCEEDED");
        assertEquals(money("14901.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(money("4901.00"), exposure.dailyExposure(fixture.accountId().value(),
                LocalDate.of(2026, 12, 17)));
    }

    @Test
    void sixthQualifyingAttemptPersistsRejectionAndFixedVelocityBlock() {
        var fixture = fixture(AccountRole.CUSTOMER, "1000.00");
        for (int index = 0; index < 5; index++) {
            seedQualifyingAttempt(fixture, testClock.instant().minusSeconds(5 - index), "velocity-seed-" + index);
        }

        var result = admit(fixture, "sixth-attempt");

        assertRejected(fixture, result, "VELOCITY_LIMIT_EXCEEDED");
        assertEquals(6, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(money("1000.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(1, count("SELECT count(*) FROM account_blocks WHERE account_id = ? AND kind = 'VELOCITY'",
                fixture.accountId().value()));
        var block = jdbc.queryForMap("SELECT reason_code, starts_at, expires_at, source_reference FROM account_blocks "
                + "WHERE account_id = ? AND kind = 'VELOCITY'", fixture.accountId().value());
        assertEquals("VELOCITY_LIMIT_EXCEEDED", block.get("reason_code"));
        assertEquals(testClock.instant().truncatedTo(ChronoUnit.MICROS),
                ((java.sql.Timestamp) block.get("starts_at")).toInstant());
        assertEquals(testClock.instant().plus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MICROS),
                ((java.sql.Timestamp) block.get("expires_at")).toInstant());
        assertEquals(paymentId(result).toString(), block.get("source_reference"));
        assertEquals(1, count("SELECT count(*) FROM audit_log_entries WHERE action = "
                + "'ACCOUNT_VELOCITY_BLOCK_CREATED' AND actor_account_id = ?", fixture.accountId().value()));
    }

    @Test
    void activeVelocityBlockRejectsNewPaymentWithoutExtendingBlock() {
        var fixture = fixture(AccountRole.CUSTOMER, "1000.00");
        jdbc.update("INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at, expires_at, "
                        + "created_by_account_id, source_reference) VALUES (?, ?, 'VELOCITY', 'VELOCITY_LIMIT_EXCEEDED', "
                        + "CURRENT_TIMESTAMP - INTERVAL '1 minute', CURRENT_TIMESTAMP + INTERVAL '9 minutes', ?, 'existing')",
                UUID.randomUUID(), fixture.accountId().value(), fixture.accountId().value());
        var blockBefore = jdbc.queryForMap("SELECT starts_at, expires_at FROM account_blocks WHERE account_id = ?",
                fixture.accountId().value());
        var auditBefore = count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value());

        var failure = assertThrows(PaymentUseCases.PaymentFailure.class,
                () -> admit(fixture, "blocked-new-request"));

        assertEquals(PaymentUseCases.Error.ACCOUNT_BLOCKED, failure.error());
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "blocked-new-request"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(1, count("SELECT count(*) FROM account_blocks WHERE account_id = ?", fixture.accountId().value()));
        var blockAfter = jdbc.queryForMap("SELECT starts_at, expires_at FROM account_blocks WHERE account_id = ?",
                fixture.accountId().value());
        assertEquals(blockBefore, blockAfter);
        assertEquals(auditBefore, count("SELECT count(*) FROM audit_log_entries WHERE actor_account_id = ?",
                fixture.accountId().value()));
        assertEquals(money("1000.00"), wallet.balance(fixture.walletId()).available());
    }

    @Test
    void lifecycleAuditFailureRollsBackPaymentAttemptHoldLedgerAndWalletBalances() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var before = wallet.balance(fixture.walletId());
        var historyBefore = count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value());
        var movementBefore = count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value());
        var ledgerBefore = count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value());
        var auditBefore = count("SELECT count(*) FROM audit_log_entries WHERE action = 'PAYMENT_ADMISSION' "
                + "AND actor_account_id = ?", fixture.accountId().value());
        installAuditFailure();

        try {
            assertThrows(RuntimeException.class, () -> admission.admit(
                    new PayCommand(new QuoteId(fixture.quoteId()), "audit-fail"), fixture.actor()));
        } finally {
            removeAuditFailure();
        }
        assertEquals(before, wallet.balance(fixture.walletId()));
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "audit-fail"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(auditBefore, count("SELECT count(*) FROM audit_log_entries WHERE action = 'PAYMENT_ADMISSION' "
                + "AND actor_account_id = ?", fixture.accountId().value()));
        assertEquals(historyBefore, count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value()));
        assertEquals(movementBefore, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value()));
        assertEquals(ledgerBefore, count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value()));
    }

    @Test
    void finalHistoryFailureRollsBackWalletAndAdmissionEffects() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var before = wallet.balance(fixture.walletId());
        var historyBefore = count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value());
        var movementBefore = count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value());
        var ledgerBefore = count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value());
        jdbc.execute("CREATE FUNCTION reject_admission_history() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.sequence_no = 2 THEN RAISE EXCEPTION 'admission history rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_admission_history_trigger BEFORE INSERT ON payment_status_history "
                + "FOR EACH ROW EXECUTE FUNCTION reject_admission_history()");

        try {
            assertThrows(RuntimeException.class, () -> admission.admit(
                    new PayCommand(new QuoteId(fixture.quoteId()), "history-fail"), fixture.actor()));
        } finally {
            jdbc.execute("DROP TRIGGER reject_admission_history_trigger ON payment_status_history");
            jdbc.execute("DROP FUNCTION reject_admission_history()");
        }
        assertEquals(before, wallet.balance(fixture.walletId()));
        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "history-fail"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(historyBefore, count("SELECT count(*) FROM payment_status_history WHERE payment_id IN "
                + "(SELECT payment_id FROM payments WHERE payer_account_id = ?)", fixture.accountId().value()));
        assertEquals(movementBefore, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ?",
                fixture.walletId().value()));
        assertEquals(ledgerBefore, count("SELECT count(*) FROM ledger_entries WHERE ledger_account_id IN "
                + "(SELECT ledger_account_id FROM ledger_accounts WHERE wallet_id = ?)", fixture.walletId().value()));
    }

    private void installAuditFailure() {
        jdbc.execute("CREATE FUNCTION reject_payment_audit() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.action = 'PAYMENT_ADMISSION' THEN RAISE EXCEPTION 'payment audit rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_payment_audit_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_payment_audit()");
    }

    private void removeAuditFailure() {
        jdbc.execute("DROP TRIGGER reject_payment_audit_trigger ON audit_log_entries");
        jdbc.execute("DROP FUNCTION reject_payment_audit()");
    }

    private Fixture fixture(AccountRole role, String funds) {
        return fixture(role, funds, VerificationLevel.BASIC, "97.50", "2.50");
    }

    private Fixture fixture(AccountRole role, String funds, VerificationLevel level, String principal, String fee) {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, "+201000" + PHONE.incrementAndGet(), "Admission Test",
                role, level));
        var walletId = new WalletId(UUID.randomUUID());
        wallets.saveAndFlush(new WalletEntity(walletId.value(), accountId.value()));
        ledgerAccounts.saveAllAndFlush(List.of(
                new LedgerAccountEntity(UUID.randomUUID(), walletId.value(), LedgerAccountEntity.Kind.AVAILABLE),
                new LedgerAccountEntity(UUID.randomUUID(), walletId.value(), LedgerAccountEntity.Kind.HELD)));
        seedFunds(walletId, funds);

        var billerId = UUID.randomUUID();
        var serviceId = UUID.randomUUID();
        var quoteId = UUID.randomUUID();
        var billerCode = "admission-" + billerId;
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'Admission Test')",
                billerId, billerCode);
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, 'POWER', 'Power')", serviceId, billerId);
        var now = testClock.instant();
        var quote = new PaymentQuoteEntity(quoteId, accountId.value(), serviceId, billerId, billerCode, "POWER",
                SUBSCRIBER, money(principal), money(fee), money(new BigDecimal(principal)
                        .add(new BigDecimal(fee)).toPlainString()),
                LocalDate.ofInstant(now, ZoneId.of("Africa/Cairo")), "pricing-test", "inquiry-test",
                now.minusSeconds(1), now.plusSeconds(300));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            quotes.insert(quote);
            entities.flush();
        });
        return new Fixture(accountId, walletId, quoteId, billerId, serviceId, billerCode,
                new Authenticated(accountId, role, new CorrelationId(UUID.randomUUID())));
    }

    private UUID saveQuote(Fixture fixture, String principal, String fee, Instant createdAt, Instant expiresAt) {
        var quoteId = UUID.randomUUID();
        var total = new BigDecimal(principal).add(new BigDecimal(fee));
        var quote = new PaymentQuoteEntity(quoteId, fixture.accountId().value(), fixture.serviceId(),
                fixture.billerId(), fixture.billerCode(), "POWER", SUBSCRIBER, money(principal), money(fee),
                money(total.toPlainString()), LocalDate.ofInstant(createdAt, ZoneId.of("Africa/Cairo")),
                "pricing-test", "inquiry-test", createdAt, expiresAt);
        inTransaction(() -> {
            quotes.insert(quote);
            entities.flush();
            return null;
        });
        return quoteId;
    }

    private UUID seedAcceptedExposure(Fixture fixture, String principal, String fee, Instant createdAt, String key) {
        var quoteId = saveQuote(fixture, principal, fee, createdAt.minusSeconds(1), testClock.instant().plusSeconds(3600));
        var paymentId = UUID.randomUUID();
        var payment = new PaymentEntity(paymentId, "PAY-" + paymentId, fixture.accountId().value(),
                fixture.walletId().value(), quoteId, fixture.billerId(), key, createdAt);
        inTransaction(() -> {
            payments.insert(payment);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 1, null, PaymentStatus.INITIATED,
                    "ADMITTED", null, createdAt));
            entities.flush();
            var holdResult = wallet.hold(new WalletPort.HoldCommand(fixture.accountId(), fixture.walletId(),
                    new PaymentId(paymentId), fixture.billerCode(), money(principal), money(fee),
                    new WalletPort.OperationKey("seed:" + paymentId), fixture.actor()));
            assertInstanceOf(WalletPort.Held.class, holdResult);
            payment.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 2, PaymentStatus.INITIATED,
                    PaymentStatus.FUNDS_HELD, "PAYMENT_ADMITTED", null, createdAt));
            audit.append(new AuditFact(UUID.randomUUID(), fixture.actor(), "PAYMENT_ADMISSION", "PAYMENT_ADMITTED",
                    createdAt, "PAYMENT", paymentId.toString(), Optional.empty()));
            entities.flush();
            return null;
        });
        return paymentId;
    }

    private void seedQualifyingAttempt(Fixture fixture, Instant attemptedAt, String key) {
        var paymentId = UUID.randomUUID();
        var payment = new PaymentEntity(paymentId, "PAY-" + paymentId, fixture.accountId().value(),
                fixture.walletId().value(), fixture.quoteId(), fixture.billerId(), key, attemptedAt);
        inTransaction(() -> {
            payments.insert(payment);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 1, null, PaymentStatus.INITIATED,
                    "ADMITTED", null, attemptedAt));
            payment.transitionTo(PaymentStatus.REJECTED, "PAYMENT_BELOW_MINIMUM", null);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 2, PaymentStatus.INITIATED,
                    PaymentStatus.REJECTED, "PAYMENT_BELOW_MINIMUM", null, attemptedAt));
            fraud.recordAttempt(new FraudPort.AttemptContext(fixture.accountId(), new PaymentId(paymentId), attemptedAt));
            entities.flush();
            return null;
        });
    }

    private void addActiveVelocityBlock(Fixture fixture) {
        jdbc.update("INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at, expires_at, "
                        + "created_by_account_id, source_reference) VALUES (?, ?, 'VELOCITY', "
                        + "'VELOCITY_LIMIT_EXCEEDED', CURRENT_TIMESTAMP - INTERVAL '1 minute', "
                        + "CURRENT_TIMESTAMP + INTERVAL '9 minutes', ?, 'existing')",
                UUID.randomUUID(), fixture.accountId().value(), fixture.accountId().value());
    }

    private PayResult admit(Fixture fixture, String key) {
        return admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), key), fixture.actor());
    }

    private void assertRejected(Fixture fixture, PayResult result, String reason) {
        assertEquals(PayDisposition.CREATED, result.disposition());
        assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
        assertEquals(Optional.of(reason), result.payment().resultCode());
        var paymentId = paymentId(result);
        assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.REJECTED),
                history.findByIdPaymentIdOrderByIdSequenceNoAsc(paymentId).stream()
                        .map(PaymentStatusHistoryEntity::toStatus).toList());
        assertEquals(reason, jdbc.queryForObject("SELECT reason_code FROM payment_status_history "
                + "WHERE payment_id = ? AND sequence_no = 2", String.class, paymentId));
        assertEquals(1, count("SELECT count(*) FROM payment_attempts WHERE payment_id = ?", paymentId));
        assertEquals(1, count("SELECT count(*) FROM audit_log_entries WHERE source_module = 'PAYMENT' "
                + "AND object_reference = ? AND action = 'PAYMENT_ADMISSION' AND reason_code = ?",
                paymentId.toString(), "PAYMENT_REJECTED_" + reason));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ?", paymentId));
    }

    private Money totalExposure(Fixture fixture) {
        return exposure.dailyExposure(fixture.accountId().value(),
                LocalDate.ofInstant(testClock.instant(), ZoneId.of("Africa/Cairo")));
    }

    private void advancePaymentToCompleted(Fixture fixture, UUID paymentId) {
        var sentAt = testClock.instant().plusSeconds(1);
        var completedAt = sentAt.plusSeconds(1);
        inTransaction(() -> {
            var payment = payments.findById(paymentId).orElseThrow();
            payment.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 3, PaymentStatus.FUNDS_HELD,
                    PaymentStatus.SENT_TO_BILLER, "PAYMENT_DISPATCHED", null, sentAt));
            var holdId = wallet.findHoldByPaymentId(new PaymentId(paymentId)).orElseThrow();
            var capture = wallet.capture(new WalletPort.CaptureCommand(new PaymentId(paymentId), holdId,
                    new WalletPort.OperationKey("payment:" + paymentId + ":capture"), fixture.actor()));
            audit.append(new AuditFact(capture.value(), fixture.actor(), "CAPTURE", "BILLER_CONFIRMED", completedAt,
                    "PAYMENT", paymentId.toString(), Optional.of(capture.value())));
            payment.transitionTo(PaymentStatus.COMPLETED, "PROVIDER_INTERNAL_SUCCESS", "SAFE-RECEIPT-42");
            history.insert(new PaymentStatusHistoryEntity(paymentId, 4, PaymentStatus.SENT_TO_BILLER,
                    PaymentStatus.COMPLETED, "BILLER_CONFIRMED", null, completedAt));
            entities.flush();
            return null;
        });
    }

    private void advancePaymentToUnknown(UUID paymentId) {
        var sentAt = testClock.instant().plusSeconds(1);
        var unknownAt = sentAt.plusSeconds(1);
        inTransaction(() -> {
            var payment = payments.findById(paymentId).orElseThrow();
            payment.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 3, PaymentStatus.FUNDS_HELD,
                    PaymentStatus.SENT_TO_BILLER, "PAYMENT_DISPATCHED", null, sentAt));
            payment.transitionTo(PaymentStatus.UNKNOWN, "PROVIDER_INTERNAL_TIMEOUT", null);
            history.insert(new PaymentStatusHistoryEntity(paymentId, 4, PaymentStatus.SENT_TO_BILLER,
                    PaymentStatus.UNKNOWN, "PROVIDER_OUTCOME_UNCERTAIN", null, unknownAt));
            entities.flush();
            return null;
        });
    }

    private AdmissionEffects admissionEffects(Fixture fixture, String key, UUID paymentId) {
        return new AdmissionEffects(
                count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                        fixture.accountId().value(), key),
                count("SELECT count(*) FROM payment_attempts WHERE payment_id = ?", paymentId),
                count("SELECT count(*) FROM payment_status_history WHERE payment_id = ?", paymentId),
                count("SELECT count(*) FROM financial_movements WHERE payment_id = ?", paymentId),
                count("SELECT count(*) FROM ledger_entries le JOIN financial_movements fm USING (movement_id) "
                        + "WHERE fm.payment_id = ?", paymentId),
                count("SELECT count(*) FROM audit_log_entries WHERE source_module = 'PAYMENT' "
                        + "AND object_reference = ?", paymentId.toString()),
                wallet.balance(fixture.walletId()));
    }

    private List<PayResult> concurrently(Fixture fixture, List<PayCommand> commands) throws Exception {
        var executor = Executors.newFixedThreadPool(commands.size());
        var barrier = new CyclicBarrier(commands.size());
        try {
            var futures = commands.stream().map(command -> executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return admission.admit(command, fixture.actor());
            })).toList();
            return futures.stream().map(future -> {
                try {
                    return future.get(10, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException("Concurrent admission failed", failure);
                }
            }).toList();
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "Admission workers did not terminate");
        }
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private void assertPaymentFailure(PaymentUseCases.Error expected, Runnable operation) {
        var failure = assertThrows(PaymentFailure.class, operation::run);
        assertEquals(expected, failure.error());
    }

    private static UUID paymentId(PayResult result) {
        return UUID.fromString(result.payment().reference().value().substring(4));
    }

    private void seedFunds(WalletId walletId, String amountValue) {
        var clearing = ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null,
                LedgerAccountEntity.Kind.CARD_CLEARING, "TEST_CLEARING." + UUID.randomUUID()));
        var available = ledgerAccounts.findByWalletIdAndKind(walletId.value(), LedgerAccountEntity.Kind.AVAILABLE)
                .orElseThrow();
        var movement = UUID.randomUUID();
        var amount = new BigDecimal(amountValue);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var topUp = UUID.randomUUID();
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, "
                    + "status) VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')", topUp, walletId.value(),
                    "seed-" + topUp, amount);
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movement, "seed:" + movement, walletId.value(), topUp);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movement, clearing.id(), amount.negate(),
                    movement, available.id(), amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movement);
        });
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }

    private record Fixture(AccountId accountId, WalletId walletId, UUID quoteId, UUID billerId, UUID serviceId,
            String billerCode, Authenticated actor) {
    }

    private record AdmissionEffects(int payments, int attempts, int history, int movements, int ledgerEntries,
            int paymentAuditFacts, WalletPort.BalanceView balance) {
    }
}
