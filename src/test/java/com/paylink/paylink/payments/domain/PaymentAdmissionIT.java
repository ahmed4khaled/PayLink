package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.Objects;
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
import com.paylink.paylink.fraud.api.LimitConfigurationPort;
import com.paylink.paylink.fraud.api.LimitConfigurationPort.Update;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.payments.application.PaymentDispatcher;
import com.paylink.paylink.payments.application.PaymentRecoveryWorker;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"paylink.payment.recovery.enabled=true",
                "paylink.payment.recovery.poll-interval-millis=3600000"})
class PaymentAdmissionIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE = new AtomicInteger(7200);
    private static final Map<String, String> SUBSCRIBER = Map.of("meter", "0004321");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private PaymentAdmissionService admission;
    @Autowired private PaymentLifecycleService lifecycle;
    @Autowired private PaymentDispatchTransactions dispatches;
    @Autowired private PaymentDispatcher dispatcher;
    @Autowired private PaymentOutcomeProcessor outcomes;
    @Autowired private PaymentRecoveryTransactions recovery;
    @Autowired private PaymentRecoveryWorker recoveryWorker;
    @Autowired private ScheduledTaskHolder scheduledTasks;
    @Autowired private WalletPort wallet;
    @Autowired private AccountRepository accounts;
    @Autowired private WalletRepository wallets;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private PaymentQuoteRepository quotes;
    @Autowired private PaymentRepository payments;
    @Autowired private PaymentStatusHistoryRepository history;
    @Autowired private DailyExposureService exposure;
    @Autowired private FraudPort fraud;
    @Autowired private LimitConfigurationPort limits;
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
    void adminLimitUpdateIsUsedBySubsequentPaymentAdmissionWithoutRestart() {
        var admin = fixture(AccountRole.ADMIN, "1.00");
        var payer = fixture(AccountRole.CUSTOMER, "200.00");
        var before = limits.current();
        var limited = limits.update(new Update(before.version(), money("50.00"), before.verifiedDailyLimit(),
                before.singleMinimum(), before.singleMaximum()), admin.actor());

        try {
            var result = admission.admit(new PayCommand(new QuoteId(payer.quoteId()), "runtime-limit-change"),
                    payer.actor());

            assertEquals(PaymentUseCases.PaymentState.REJECTED, result.payment().state());
            assertEquals("DAILY_LIMIT_EXCEEDED", result.payment().resultCode().orElseThrow());
            assertEquals(money("200.00"), wallet.balance(payer.walletId()).available());
            assertEquals(money("0.00"), wallet.balance(payer.walletId()).held());
        } finally {
            limits.update(new Update(limited.version(), before.basicDailyLimit(), before.verifiedDailyLimit(),
                    before.singleMinimum(), before.singleMaximum()), admin.actor());
        }
    }

    @Test
    void lifecycleRejectsAmbientTransactionBeforeAdmissionOrFinancialEffects() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var command = new PayCommand(new QuoteId(fixture.quoteId()), "ambient-lifecycle");
        var auditBefore = count("SELECT count(*) FROM audit_log_entries");

        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> lifecycle.pay(command, fixture.actor())));

        assertEquals(0, count("SELECT count(*) FROM payments WHERE payer_account_id = ? AND idempotency_key = ?",
                fixture.accountId().value(), "ambient-lifecycle"));
        assertEquals(0, count("SELECT count(*) FROM payment_attempts WHERE payer_account_id = ?",
                fixture.accountId().value()));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE wallet_id = ? AND kind = 'HOLD'",
                fixture.walletId().value()));
        assertEquals(money("200.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(auditBefore, count("SELECT count(*) FROM audit_log_entries"));
    }

    @Test
    void dispatcherRejectsAmbientTransactionBeforeRequiresNewClaim() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "ambient-dispatch"),
                fixture.actor());
        var id = paymentId(admitted);
        var historyBefore = history.findByIdPaymentIdOrderByIdSequenceNoAsc(id).size();

        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> dispatcher.dispatch(admitted.payment().reference(), fixture.actor())));

        assertEquals(PaymentStatus.FUNDS_HELD, payments.findById(id).orElseThrow().status());
        assertEquals(historyBefore, history.findByIdPaymentIdOrderByIdSequenceNoAsc(id).size());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'HOLD'", id));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind <> 'HOLD'", id));
    }

    @Test
    void enabledRecoveryWorkerIsRegisteredWithSpringScheduling() {
        assertFalse(scheduledTasks.getScheduledTasks().isEmpty());
    }

    @Test
    void staleDispatchRecoveryFailureForOnePaymentDoesNotRollbackAnother() {
        var failedFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var healthyFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var failed = admission.admit(new PayCommand(new QuoteId(failedFixture.quoteId()), "stale-fails"),
                failedFixture.actor());
        var healthy = admission.admit(new PayCommand(new QuoteId(healthyFixture.quoteId()), "stale-continues"),
                healthyFixture.actor());
        dispatches.claim(failed.payment().reference(), failedFixture.actor()).orElseThrow();
        dispatches.claim(healthy.payment().reference(), healthyFixture.actor()).orElseThrow();
        var failedId = paymentId(failed);
        var healthyId = paymentId(healthy);
        testClock.setInstant(testClock.instant().plusSeconds(16));
        installAuditObjectFailure(failedId.toString());
        try {
            recoveryWorker.recoverStaleDispatches();
        } finally {
            removeAuditObjectFailure();
        }

        assertEquals(PaymentStatus.SENT_TO_BILLER, payments.findById(failedId).orElseThrow().status());
        assertEquals(PaymentStatus.UNKNOWN, payments.findById(healthyId).orElseThrow().status());
        assertEquals(3, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ?", healthyId));
        assertEquals(money("100.00"), wallet.balance(healthyFixture.walletId()).held());
    }

    @Test
    void dispatchClaimCommitsStableCorrelationBeforeProviderAndOnlyOneCallerCanClaim() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "dispatch-once"),
                fixture.actor());

        var claims = concurrentlyClaim(admitted.payment().reference(), fixture.actor());
        var claimed = claims.stream().filter(Optional::isPresent).map(Optional::orElseThrow).toList();
        var first = claimed.getFirst();

        assertEquals(PaymentStatus.SENT_TO_BILLER,
                payments.findByPublicReference(admitted.payment().reference().value()).orElseThrow().status());
        assertEquals(first.request().correlation().value(), first.reference().value());
        assertEquals(1, claimed.size());
        assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD, PaymentStatus.SENT_TO_BILLER),
                history.findByIdPaymentIdOrderByIdSequenceNoAsc(first.paymentId().value()).stream()
                        .map(PaymentStatusHistoryEntity::toStatus).toList());
    }

    @Test
    void definitiveSuccessCapturesOncePublishesAfterCommitAndRejectsConflictingReplay() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "outcome-success"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var evidence = outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "provider-receipt-1");

        var applied = outcomes.apply(evidence);
        var replay = outcomes.apply(evidence);
        var contradiction = outcomes.apply(outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED, "provider-refusal-2"));

        assertEquals(PaymentUseCases.PaymentState.COMPLETED, applied.current().state());
        assertEquals(PaymentUseCases.OutcomeDisposition.DUPLICATE, replay.disposition());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, contradiction.disposition());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                paymentId(admitted)));
        assertEquals(0, wallet.balance(fixture.walletId()).held().amount().compareTo(BigDecimal.ZERO));
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(admitted)));
    }

    @Test
    void agentSuccessAwardsAcceptedFeeCommissionExactlyOnce() {
        var fixture = fixture(AccountRole.AGENT, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "agent-commission"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var evidence = outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "provider-agent-receipt");

        outcomes.apply(evidence);
        outcomes.apply(evidence);

        assertEquals(1, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", paymentId(admitted)));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'COMMISSION'",
                paymentId(admitted)));
    }

    @Test
    void concurrentDuplicateSuccessOutcomesCaptureAndCommissionOnce() throws Exception {
        var fixture = fixture(AccountRole.AGENT, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "concurrent-outcome"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var evidence = outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "concurrent-provider-receipt");

        var results = concurrentlyApplyOutcome(evidence);

        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.APPLIED).count());
        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.DUPLICATE).count());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                paymentId(admitted)));
        assertEquals(1, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", paymentId(admitted)));
    }

    @Test
    void completedDuplicateMustMatchReceiptReasonAndEvidenceWhileSourceMayDiffer() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "material-replay"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var evidence = outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.CONFIRMED,
                "same-provider-evidence");

        assertEquals(PaymentUseCases.OutcomeDisposition.APPLIED, outcomes.apply(evidence).disposition());
        var statusChannelReplay = new PaymentUseCases.OutcomeEvidence(evidence.reference(), evidence.billerCode(),
                PaymentUseCases.EvidenceSource.BILLER_STATUS_QUERY, evidence.kind(), evidence.reasonCode(),
                evidence.evidenceRef(), evidence.observedAt().plusSeconds(1), evidence.correlationId(),
                evidence.receiptReference());
        assertEquals(PaymentUseCases.OutcomeDisposition.DUPLICATE, outcomes.apply(statusChannelReplay).disposition());

        var changedReceipt = new PaymentUseCases.OutcomeEvidence(evidence.reference(), evidence.billerCode(),
                evidence.source(), evidence.kind(), evidence.reasonCode(), evidence.evidenceRef(),
                evidence.observedAt(), evidence.correlationId(), Optional.of("different-safe-receipt"));
        var changedReason = new PaymentUseCases.OutcomeEvidence(evidence.reference(), evidence.billerCode(),
                evidence.source(), evidence.kind(), "OTHER_CONFIRMED_REASON", evidence.evidenceRef(),
                evidence.observedAt(), evidence.correlationId(), evidence.receiptReference());
        var changedReference = new PaymentUseCases.OutcomeEvidence(evidence.reference(), evidence.billerCode(),
                evidence.source(), evidence.kind(), evidence.reasonCode(), Optional.of("other-evidence-reference"),
                evidence.observedAt(), evidence.correlationId(), evidence.receiptReference());

        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, outcomes.apply(changedReceipt).disposition());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, outcomes.apply(changedReason).disposition());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, outcomes.apply(changedReference).disposition());
        assertEquals(evidence.receiptReference(), admission.admit(new PayCommand(new QuoteId(fixture.quoteId()),
                "material-replay"), fixture.actor()).payment().receiptReference());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                paymentId(admitted)));
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(admitted)));
    }

    @Test
    void auditFailureAfterCaptureAndCommissionRollsBackAllFinancialEffectsAndNotification() {
        var fixture = fixture(AccountRole.AGENT, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "commission-rollback"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var id = paymentId(admitted);
        installAuditActionFailure("AGENT_COMMISSION_AWARDED");
        try {
            assertThrows(RuntimeException.class, () -> outcomes.apply(outcome(fixture,
                    admitted.payment().reference(), PaymentUseCases.EvidenceKind.CONFIRMED,
                    "provider-rollback-receipt")));
        } finally {
            removeAuditActionFailure();
        }

        assertEquals(PaymentStatus.SENT_TO_BILLER, payments.findById(id).orElseThrow().status());
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", id));
        assertEquals(0, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", id));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(0, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));
    }

    @Test
    void auditFailureAfterReleaseRollsBackRefundLedgerHistoryAndNotification() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "release-rollback"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var id = paymentId(admitted);
        installAuditActionFailure("PAYMENT_HOLD_RELEASED");
        try {
            assertThrows(RuntimeException.class, () -> outcomes.apply(outcome(fixture,
                    admitted.payment().reference(), PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED,
                    "release-rollback-evidence")));
        } finally {
            removeAuditActionFailure();
        }

        assertEquals(PaymentStatus.SENT_TO_BILLER, payments.findById(id).orElseThrow().status());
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'", id));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(0, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));
    }

    @Test
    void definitiveFailureReleasesFullHoldAndUnknownKeepsFundsHeldWithThreeDurableAttempts() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "unknown-then-fail"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var uncertain = outcomes.apply(outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        var id = paymentId(admitted);
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, uncertain.current().state());
        assertEquals(3, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ?", id));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());

        testClock.setInstant(testClock.instant().plusSeconds(60));
        var due = recovery.dueIds().stream().filter(attempt -> attempt.paymentId().equals(id)).findFirst()
                .orElseThrow();
        assertTrue(recovery.claim(due).isPresent());
        outcomes.apply(recoveredOutcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED, "provider-refusal-final"), Optional.of(due));

        assertEquals(PaymentStatus.REFUNDED, payments.findById(id).orElseThrow().status());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'", id));
        assertEquals(money("200.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(0, wallet.balance(fixture.walletId()).held().amount().compareTo(BigDecimal.ZERO));
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));
        assertEquals("DEFINITIVELY_FAILED", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = ?",
                String.class, id, due.attemptNo()));
    }

    @Test
    void unknownPaymentRecoversToSuccessAndFinishesItsClaimWithTheFinancialOutcome() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "unknown-then-success"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        outcomes.apply(outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        testClock.setInstant(testClock.instant().plusSeconds(60));
        var paymentId = paymentId(admitted);
        var due = recovery.dueIds().stream().filter(attempt -> attempt.paymentId().equals(paymentId)).findFirst()
                .orElseThrow();
        assertTrue(recovery.claim(due).isPresent());

        var result = outcomes.apply(recoveredOutcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "recovered-success-evidence"), Optional.of(due));

        var id = paymentId(admitted);
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, result.current().state());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", id));
        assertEquals(0, wallet.balance(fixture.walletId()).held().amount().compareTo(BigDecimal.ZERO));
        assertEquals("CONFIRMED", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = ?",
                String.class, id, due.attemptNo()));
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));
    }

    @Test
    void pendingSubmissionWithoutEvidenceBecomesUnknownAndLaterPendingCannotPromoteIt() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admit(fixture, "unproven-pending");
        var reference = admitted.payment().reference();
        dispatches.claim(reference, fixture.actor()).orElseThrow();
        var uncertain = outcomes.apply(outcome(fixture, reference, PaymentUseCases.EvidenceKind.PENDING, null));
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, uncertain.current().state());
        var id = paymentId(admitted);
        testClock.setInstant(testClock.instant().plusSeconds(60));
        var attempt = new StatusInquiryAttemptEntity.Id(id, 1);
        assertTrue(recovery.claim(attempt).isPresent());

        var pending = outcomes.apply(recoveredOutcome(fixture, reference, PaymentUseCases.EvidenceKind.PENDING,
                "nonfinal-status"), Optional.of(attempt));
        assertEquals(PaymentUseCases.OutcomeDisposition.NO_CHANGE, pending.disposition());
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, pending.current().state());
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, outcomes.apply(outcome(fixture, reference,
                PaymentUseCases.EvidenceKind.PENDING, "late-acceptance")).current().state());
        assertEquals(3, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ?", id));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
    }

    @Test
    void acceptedRecoveryExhaustionRetainsHoldAndConcurrentDefinitiveEvidenceSettlesOnce() throws Exception {
        var fixture = fixture(AccountRole.AGENT, "200.00");
        var admitted = admit(fixture, "async-exhausted");
        var reference = admitted.payment().reference();
        dispatches.claim(reference, fixture.actor()).orElseThrow();
        var accepted = outcome(fixture, reference, PaymentUseCases.EvidenceKind.PENDING, "validated-acceptance");
        assertEquals(PaymentUseCases.PaymentState.SENT_TO_BILLER, outcomes.apply(accepted).current().state());

        var id = paymentId(admitted);
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(20)));
        for (var attemptNo = 1; attemptNo <= 3; attemptNo++) {
            var attempt = new StatusInquiryAttemptEntity.Id(id, attemptNo);
            assertEquals(List.of(attempt), recovery.dueIds().stream()
                    .filter(candidate -> candidate.paymentId().equals(id)).toList());
            assertTrue(recovery.claim(attempt).isPresent());
            var kind = attemptNo == 1 ? PaymentUseCases.EvidenceKind.PENDING : PaymentUseCases.EvidenceKind.UNCERTAIN;
            var result = outcomes.apply(recoveredOutcome(fixture, reference, kind, null), Optional.of(attempt));
            assertEquals(PaymentUseCases.OutcomeDisposition.NO_CHANGE, result.disposition());
            assertEquals(PaymentUseCases.PaymentState.SENT_TO_BILLER, result.current().state());
        }
        assertFalse(recovery.staleDispatchIds().contains(id));
        assertTrue(recovery.dueIds().stream().noneMatch(candidate -> candidate.paymentId().equals(id)));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? "
                + "AND kind IN ('CAPTURE', 'RELEASE', 'COMMISSION')", id));
        assertEquals(0, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));

        var success = recoveredOutcome(fixture, reference, PaymentUseCases.EvidenceKind.CONFIRMED, "async-final");
        var results = concurrentlyApplyOutcome(success);
        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.APPLIED).count());
        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.DUPLICATE).count());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", id));
        assertEquals(1, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", id));
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, outcomes.apply(accepted).current().state());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, outcomes.apply(recoveredOutcome(fixture, reference,
                PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED, "contradictory-async-final")).disposition());
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'", id));
    }

    @Test
    void recoveryExhaustionLeavesUnknownAndTheOriginalHoldIntact() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "unknown-exhaustion"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        outcomes.apply(outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));

        for (int attemptNo = 1; attemptNo <= 3; attemptNo++) {
            testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(20)));
            var attemptNumber = attemptNo;
            var paymentId = paymentId(admitted);
            var due = recovery.dueIds().stream().filter(id -> id.paymentId().equals(paymentId)
                            && id.attemptNo() == attemptNumber)
                    .findFirst().orElseThrow();
            assertTrue(recovery.claim(due).isPresent());
            testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(2)).plusSeconds(1));
            assertTrue(recovery.claim(due).isEmpty());
        }

        var id = paymentId(admitted);
        var pendingDue = recovery.dueIds().stream().filter(due -> due.paymentId().equals(id)).toList();
        assertTrue(pendingDue.isEmpty(), () -> "pending due attempts: " + pendingDue);
        assertEquals(PaymentStatus.UNKNOWN, payments.findById(id).orElseThrow().status());
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertEquals(3, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ? AND outcome = 'UNCERTAIN'",
                id));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? "
                + "AND kind IN ('CAPTURE', 'RELEASE')", id));
        assertEquals(0, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?", id));
    }

    @Test
    void terminalRecoveryAttemptsCannotStarveEligibleUnknownPaymentsInTheConfiguredBatch() {
        var baseInstant = Instant.parse("2020-01-01T00:00:00Z");
        testClock.setInstant(baseInstant);
        var terminalPaymentIds = new java.util.HashSet<UUID>();
        for (int index = 0; index < 17; index++) {
            var fixture = fixture(AccountRole.CUSTOMER, "200.00");
            var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()),
                    "terminal-batch-" + index), fixture.actor());
            dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
            outcomes.apply(outcome(fixture, admitted.payment().reference(),
                    PaymentUseCases.EvidenceKind.UNCERTAIN, null));
            var terminal = outcomes.apply(outcome(fixture, admitted.payment().reference(),
                    PaymentUseCases.EvidenceKind.CONFIRMED, "late-confirmation-" + index));
            assertEquals(PaymentUseCases.PaymentState.COMPLETED, terminal.current().state());
            terminalPaymentIds.add(paymentId(admitted));
        }

        testClock.setInstant(baseInstant.plus(Duration.ofMinutes(16)));
        assertEquals(51, count("SELECT count(*) FROM status_inquiry_attempts attempt "
                + "JOIN payments payment ON payment.payment_id = attempt.payment_id "
                + "WHERE payment.status = 'COMPLETED' AND attempt.due_at <= ? AND attempt.finished_at IS NULL",
                java.sql.Timestamp.from(testClock.instant())));

        var firstFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var first = admission.admit(new PayCommand(new QuoteId(firstFixture.quoteId()), "eligible-first"),
                firstFixture.actor());
        dispatches.claim(first.payment().reference(), firstFixture.actor()).orElseThrow();
        outcomes.apply(outcome(firstFixture, first.payment().reference(),
                PaymentUseCases.EvidenceKind.UNCERTAIN, null));

        testClock.setInstant(testClock.instant().plusSeconds(1));
        var secondFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var second = admission.admit(new PayCommand(new QuoteId(secondFixture.quoteId()), "eligible-second"),
                secondFixture.actor());
        dispatches.claim(second.payment().reference(), secondFixture.actor()).orElseThrow();
        outcomes.apply(outcome(secondFixture, second.payment().reference(),
                PaymentUseCases.EvidenceKind.UNCERTAIN, null));

        testClock.setInstant(testClock.instant().plusSeconds(61));
        var expected = List.of(
                new StatusInquiryAttemptEntity.Id(paymentId(first), 1),
                new StatusInquiryAttemptEntity.Id(paymentId(second), 1));

        var selected = recovery.dueIds();

        assertTrue(selected.contains(expected.getFirst()),
                "the bounded batch must include a due UNKNOWN payment after terminal recovery rows");
        assertEquals(expected, selected,
                "selection must exclude terminal payments and preserve deterministic due-attempt order");
        assertTrue(selected.stream().noneMatch(id -> terminalPaymentIds.contains(id.paymentId())));
    }

    @Test
    void dueSelectionExcludesLeasedAttemptsAndTheirLaterAttemptsButIncludesOtherEligiblePayments() {
        var baseInstant = Instant.parse("2019-12-01T00:00:00Z");
        testClock.setInstant(baseInstant);
        var blockedFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var blocked = admission.admit(new PayCommand(new QuoteId(blockedFixture.quoteId()), "lease-fence"),
                blockedFixture.actor());
        dispatches.claim(blocked.payment().reference(), blockedFixture.actor()).orElseThrow();
        outcomes.apply(outcome(blockedFixture, blocked.payment().reference(),
                PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        var blockedPaymentId = paymentId(blocked);
        var attemptOne = new StatusInquiryAttemptEntity.Id(blockedPaymentId, 1);

        testClock.setInstant(baseInstant.plusSeconds(60));
        assertEquals(List.of(attemptOne), recovery.dueIds(), "attempts two and three are not due yet");
        assertTrue(recovery.claim(attemptOne).isPresent());
        assertTrue(recovery.claim(attemptOne).isEmpty(), "an active claim cannot be claimed twice");
        assertTrue(recovery.dueIds().isEmpty(), "the active lease is not an inquiry candidate");

        var extendedLease = testClock.instant().plus(Duration.ofMinutes(10));
        jdbc.update("UPDATE status_inquiry_attempts SET lease_until = ? WHERE payment_id = ? AND attempt_no = 1",
                java.sql.Timestamp.from(extendedLease), blockedPaymentId);
        testClock.setInstant(baseInstant.plus(Duration.ofMinutes(6)));

        var eligibleFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var eligible = admission.admit(new PayCommand(new QuoteId(eligibleFixture.quoteId()), "lease-progress"),
                eligibleFixture.actor());
        dispatches.claim(eligible.payment().reference(), eligibleFixture.actor()).orElseThrow();
        outcomes.apply(outcome(eligibleFixture, eligible.payment().reference(),
                PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        testClock.setInstant(testClock.instant().plusSeconds(61));

        assertEquals(List.of(new StatusInquiryAttemptEntity.Id(paymentId(eligible), 1)), recovery.dueIds(),
                "a leased earlier attempt must not let its later attempt block another payment");
        assertEquals(money("100.00"), wallet.balance(blockedFixture.walletId()).held());
        assertEquals(money("100.00"), wallet.balance(eligibleFixture.walletId()).held());
    }

    @Test
    void overdueRecoveryAttemptsSerializeAndExpiredLeaseConsumesOnlyItsAttempt() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "ordered-overdue"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        outcomes.apply(outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(20)));
        var paymentId = paymentId(admitted);
        var attemptOne = new StatusInquiryAttemptEntity.Id(paymentId, 1);
        var attemptTwo = new StatusInquiryAttemptEntity.Id(paymentId, 2);
        assertEquals(List.of(attemptOne), recovery.dueIds().stream()
                        .filter(id -> id.paymentId().equals(paymentId)).toList(),
                "the batch exposes only the earliest unfinished attempt for a payment");

        var claims = concurrentlyInquiryClaim(attemptOne, attemptTwo);

        assertEquals(1, claims.stream().filter(Optional::isPresent).count());
        assertTrue(claims.stream().filter(Optional::isPresent).map(Optional::orElseThrow)
                .allMatch(claim -> claim.id().attemptNo() == 1));
        assertTrue(recovery.claim(attemptTwo).isEmpty(), "a valid attempt-one lease fences attempt two");
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(2)).plusSeconds(1));
        var secondClaim = recovery.claim(attemptTwo);
        assertTrue(secondClaim.isPresent(), "after attempt one expires, the overdue next attempt may proceed");
        assertEquals("UNCERTAIN", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                String.class, paymentId));
        assertEquals(2, secondClaim.orElseThrow().id().attemptNo());
        assertTrue(dispatches.claim(admitted.payment().reference(), fixture.actor()).isEmpty(),
                "recovery never resubmits the original provider payment");
    }

    @Test
    void recoveryEvidenceMustMatchClaimAndLateEvidenceCannotOverwriteFinishedAttempt() {
        var firstFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var secondFixture = fixture(AccountRole.CUSTOMER, "200.00");
        var first = admit(firstFixture, "recovery-owner");
        var second = admit(secondFixture, "recovery-target");
        dispatches.claim(first.payment().reference(), firstFixture.actor()).orElseThrow();
        dispatches.claim(second.payment().reference(), secondFixture.actor()).orElseThrow();
        outcomes.apply(outcome(firstFixture, first.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        outcomes.apply(outcome(secondFixture, second.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        testClock.setInstant(testClock.instant().plusSeconds(60));
        var firstId = paymentId(first);
        var secondId = paymentId(second);
        var firstAttempt = recovery.dueIds().stream().filter(id -> id.paymentId().equals(firstId)).findFirst()
                .orElseThrow();
        var secondAttempt = recovery.dueIds().stream().filter(id -> id.paymentId().equals(secondId)).findFirst()
                .orElseThrow();
        assertTrue(recovery.claim(firstAttempt).isPresent());

        var mismatched = outcomes.apply(recoveredOutcome(secondFixture, second.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "wrong-payment-attempt"), Optional.of(firstAttempt));
        var unclaimed = outcomes.apply(recoveredOutcome(secondFixture, second.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "unclaimed-attempt"), Optional.of(secondAttempt));

        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, mismatched.disposition());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, unclaimed.disposition());
        assertEquals("UNKNOWN", jdbc.queryForObject("SELECT status FROM payments WHERE payment_id = ?",
                String.class, secondId));
        assertEquals(null, jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                String.class, firstId));
        assertEquals(money("100.00"), wallet.balance(secondFixture.walletId()).held());

        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(2)).plusSeconds(1));
        assertTrue(recovery.claim(firstAttempt).isEmpty());
        var late = outcomes.apply(recoveredOutcome(firstFixture, first.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "late-but-authoritative"), Optional.of(firstAttempt));

        assertEquals(PaymentUseCases.OutcomeDisposition.APPLIED, late.disposition());
        assertEquals("UNCERTAIN", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                String.class, firstId));
        assertEquals(PaymentStatus.COMPLETED, payments.findById(firstId).orElseThrow().status());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                firstId));
    }

    @Test
    void conflictingRecoveryEvidenceDoesNotFinishItsActiveAttempt() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admit(fixture, "conflicting-recovery-evidence");
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        outcomes.apply(outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));

        testClock.setInstant(testClock.instant().plusSeconds(61));
        var id = paymentId(admitted);
        var attempt = recovery.dueIds().stream().filter(candidate -> candidate.paymentId().equals(id)).findFirst()
                .orElseThrow();
        assertTrue(recovery.claim(attempt).isPresent());

        var submission = outcomes.apply(outcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "authoritative-submission-evidence"));
        var rejectedInquiry = outcomes.apply(recoveredOutcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED, "contradictory-status-evidence"),
                Optional.of(attempt));

        assertEquals(PaymentUseCases.OutcomeDisposition.APPLIED, submission.disposition());
        assertEquals(PaymentUseCases.OutcomeDisposition.CONFLICT, rejectedInquiry.disposition());
        assertEquals(PaymentStatus.COMPLETED, payments.findById(id).orElseThrow().status());
        assertEquals(null, jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                String.class, id));
        assertEquals(null, jdbc.queryForObject(
                "SELECT finished_at FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                java.time.OffsetDateTime.class, id));
        assertEquals(0, wallet.balance(fixture.walletId()).held().amount().compareTo(BigDecimal.ZERO));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                id));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'",
                id));
    }

    @Test
    void concurrentRecoveryEvidenceAppliesOneFinancialOutcomeAndPreservesAttemptCompletion() throws Exception {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "recovery-concurrent"),
                fixture.actor());
        dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        outcomes.apply(outcome(fixture, admitted.payment().reference(), PaymentUseCases.EvidenceKind.UNCERTAIN, null));
        testClock.setInstant(testClock.instant().plusSeconds(60));
        var id = paymentId(admitted);
        var attempt = recovery.dueIds().stream().filter(candidate -> candidate.paymentId().equals(id)).findFirst()
                .orElseThrow();
        assertTrue(recovery.claim(attempt).isPresent());
        var evidence = recoveredOutcome(fixture, admitted.payment().reference(),
                PaymentUseCases.EvidenceKind.CONFIRMED, "concurrent-recovery-evidence");

        var results = concurrentlyApplyRecoveryOutcome(evidence, attempt);

        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.APPLIED).count());
        assertEquals(1, results.stream().filter(result -> result.disposition()
                == PaymentUseCases.OutcomeDisposition.DUPLICATE).count());
        assertEquals("CONFIRMED", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = 1",
                String.class, id));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", id));
    }

    @Test
    void staleDispatchRecoversByStatusOnlyAndExpiredInquiryClaimConsumesOneBoundedAttempt() {
        var fixture = fixture(AccountRole.CUSTOMER, "200.00");
        var admitted = admission.admit(new PayCommand(new QuoteId(fixture.quoteId()), "crash-after-claim"),
                fixture.actor());
        var submission = dispatches.claim(admitted.payment().reference(), fixture.actor()).orElseThrow();
        var correlation = submission.request().correlation().value();

        testClock.setInstant(testClock.instant().plusSeconds(16));
        assertTrue(recovery.moveStaleDispatchToUnknown(submission.paymentId().value()));
        assertEquals(PaymentStatus.UNKNOWN,
                payments.findById(submission.paymentId().value()).orElseThrow().status());
        assertEquals(correlation, payments.findById(submission.paymentId().value()).orElseThrow()
                .providerCorrelation());
        assertEquals(3, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ?",
                submission.paymentId().value()));

        testClock.setInstant(testClock.instant().plusSeconds(60));
        var due = recovery.dueIds().getFirst();
        assertTrue(recovery.claim(due).isPresent());
        assertTrue(recovery.claim(due).isEmpty());
        testClock.setInstant(testClock.instant().plus(Duration.ofMinutes(2)).plusSeconds(1));
        assertTrue(recovery.claim(due).isEmpty());
        assertEquals("UNCERTAIN", jdbc.queryForObject(
                "SELECT outcome FROM status_inquiry_attempts WHERE payment_id = ? AND attempt_no = ?",
                String.class, due.paymentId(), due.attemptNo()));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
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

    private void installAuditActionFailure(String action) {
        jdbc.execute("CREATE FUNCTION reject_selected_payment_audit() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.action = '" + action + "' THEN RAISE EXCEPTION 'payment audit rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_selected_payment_audit_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_selected_payment_audit()");
    }

    private void installAuditObjectFailure(String paymentId) {
        jdbc.execute("CREATE FUNCTION reject_selected_payment_object() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.object_reference = '" + paymentId
                + "' THEN RAISE EXCEPTION 'selected payment audit rejected'; END IF; "
                + "RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_selected_payment_object_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_selected_payment_object()");
    }

    private void removeAuditObjectFailure() {
        jdbc.execute("DROP TRIGGER reject_selected_payment_object_trigger ON audit_log_entries");
        jdbc.execute("DROP FUNCTION reject_selected_payment_object()");
    }

    private void removeAuditActionFailure() {
        jdbc.execute("DROP TRIGGER reject_selected_payment_audit_trigger ON audit_log_entries");
        jdbc.execute("DROP FUNCTION reject_selected_payment_audit()");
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

    private List<Optional<PaymentDispatchTransactions.Submission>> concurrentlyClaim(
            PaymentUseCases.PaymentReference reference, Authenticated actor) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return dispatches.claim(reference, actor);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return dispatches.claim(reference, actor);
            });
            return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
        }
    }

    private List<PaymentUseCases.OutcomeResult> concurrentlyApplyOutcome(
            PaymentUseCases.OutcomeEvidence evidence) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return outcomes.apply(evidence);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return outcomes.apply(evidence);
            });
            return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
        }
    }

    private List<Optional<PaymentRecoveryTransactions.InquiryClaim>> concurrentlyInquiryClaim(
            StatusInquiryAttemptEntity.Id firstId, StatusInquiryAttemptEntity.Id secondId) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return recovery.claim(firstId);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return recovery.claim(secondId);
            });
            return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
        }
    }

    private List<PaymentUseCases.OutcomeResult> concurrentlyApplyRecoveryOutcome(
            PaymentUseCases.OutcomeEvidence evidence, StatusInquiryAttemptEntity.Id attempt) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return outcomes.apply(evidence, Optional.of(attempt));
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return outcomes.apply(evidence, Optional.of(attempt));
            });
            return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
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

    private PaymentUseCases.OutcomeEvidence outcome(Fixture fixture, PaymentUseCases.PaymentReference reference,
            PaymentUseCases.EvidenceKind kind, String evidenceRef) {
        var receipt = kind == PaymentUseCases.EvidenceKind.CONFIRMED
                ? Optional.of("SAFE-RECEIPT-" + UUID.nameUUIDFromBytes(
                        Objects.requireNonNull(evidenceRef).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                : Optional.<String>empty();
        return new PaymentUseCases.OutcomeEvidence(reference, fixture.billerCode(),
                PaymentUseCases.EvidenceSource.BILLER_SUBMISSION, kind,
                kind == PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED ? "BILLER_DECLINED" : "CONFIRMED",
                Optional.ofNullable(evidenceRef), testClock.instant(), fixture.actor().correlationId(), receipt);
    }

    private PaymentUseCases.OutcomeEvidence recoveredOutcome(Fixture fixture,
            PaymentUseCases.PaymentReference reference, PaymentUseCases.EvidenceKind kind, String evidenceRef) {
        var receipt = kind == PaymentUseCases.EvidenceKind.CONFIRMED
                ? Optional.of("SAFE-RECEIPT-" + UUID.nameUUIDFromBytes(
                        Objects.requireNonNull(evidenceRef).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                : Optional.<String>empty();
        return new PaymentUseCases.OutcomeEvidence(reference, fixture.billerCode(),
                PaymentUseCases.EvidenceSource.BILLER_STATUS_QUERY, kind,
                kind == PaymentUseCases.EvidenceKind.DEFINITIVELY_FAILED ? "BILLER_DECLINED" : "CONFIRMED",
                Optional.ofNullable(evidenceRef), testClock.instant(), fixture.actor().correlationId(), receipt);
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
