package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.application.PaymentRecoveryWorker;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountEntity;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountRepository;
import com.paylink.paylink.wallet.infrastructure.WalletEntity;
import com.paylink.paylink.wallet.infrastructure.WalletRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "paylink.payment.recovery.enabled=true",
        "paylink.payment.recovery.poll-interval-millis=100",
        "electroco.v1.payment-timeout=PT1S",
        "paylink.payment.dispatch-stale-after=PT2M",
        "paylink.payment.recovery-claim-lease=PT3M"
})
class PaymentLifecycleIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE = new AtomicInteger(8100);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicReference<String> NEXT_OUTCOME = new AtomicReference<>("CONFIRMED");
    private static final AtomicInteger SUBMITS = new AtomicInteger();
    private static final AtomicInteger STATUS_READS = new AtomicInteger();
    private static final Map<String, Integer> STATUS_READS_BY_CORRELATION = new ConcurrentHashMap<>();
    private static final Map<String, String> PROVIDER_RESULTS = new ConcurrentHashMap<>();
    private static final List<String> SUBMIT_CORRELATIONS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final List<Boolean> CLAIM_VISIBLE_AT_PROVIDER = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static HttpServer provider;

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private PaymentLifecycleService lifecycle;
    @Autowired private PaymentAdmissionService admission;
    @Autowired private PaymentRecoveryWorker recoveryWorker;
    @Autowired private PaymentRecoveryTransactions recovery;
    @Autowired private PaymentOutcomeProcessor outcomes;
    @Autowired private ScheduledTaskHolder scheduledTasks;
    @Autowired private WalletPort wallet;
    @Autowired private AccountRepository accounts;
    @Autowired private WalletRepository wallets;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private PaymentQuoteRepository quotes;
    @Autowired private PaymentRepository payments;
    @Autowired private PaymentStatusHistoryRepository history;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entities;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private MutableClock testClock;

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        MutableClock lifecycleTestClock() {
            return new MutableClock();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant = new AtomicReference<>(Instant.now());

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new UnsupportedOperationException("Lifecycle test clock is UTC");
            }
            return this;
        }
        @Override public Instant instant() { return instant.get(); }
        void setInstant(Instant value) { instant.set(value); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ensureProvider();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("electroco.v1.base-url", () -> "http://localhost:" + provider.getAddress().getPort());
    }

    @BeforeEach
    void alignClock() {
        testClock.setInstant(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minusSeconds(30));
        NEXT_OUTCOME.set("CONFIRMED");
        PROVIDER_RESULTS.clear();
        SUBMIT_CORRELATIONS.clear();
        SUBMITS.set(0);
        STATUS_READS.set(0);
        STATUS_READS_BY_CORRELATION.clear();
        CLAIM_VISIBLE_AT_PROVIDER.clear();
    }

    @AfterAll
    static void stopProvider() {
        if (provider != null) {
            provider.stop(0);
        }
    }

    @Test
    void completeLifecycleCoversSuccessReplayCommissionFailureTimeoutRecoveryAndScheduledDispatch()
            throws Exception {
        assertFalse(scheduledTasks.getScheduledTasks().isEmpty());

        var customer = fixture(AccountRole.CUSTOMER, "200.00", "customer-success");
        var customerCommand = command(customer, "customer-once");
        var customerResult = lifecycle.pay(customerCommand, customer.actor());
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, customerResult.payment().state());
        assertEquals(PaymentUseCases.PayDisposition.CREATED, customerResult.disposition());
        assertCustomerFinalEffects(customer, customerResult, "COMPLETED", "CAPTURE", "SUCCESS");
        assertEquals(1, SUBMITS.get());
        assertEquals(1, submitCount(customerResult));

        var replay = lifecycle.pay(customerCommand, customer.actor());
        assertEquals(PaymentUseCases.PayDisposition.REPLAYED, replay.disposition());
        assertEquals(customerResult.payment().reference(), replay.payment().reference());
        assertEquals(1, SUBMITS.get(), "identical replay cannot dispatch again");
        assertEquals(1, submitCount(customerResult));

        var agent = fixture(AccountRole.AGENT, "200.00", "agent-success");
        var agentResult = lifecycle.pay(command(agent, "agent-once"), agent.actor());
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, agentResult.payment().state());
        assertEquals(money("101.00"), wallet.balance(agent.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(agent.walletId()).held());
        assertEquals(1, count("SELECT count(*) FROM commission_awards WHERE payment_id = ? AND amount = 1.00",
                paymentId(agentResult)));
        assertFinancialRows(agentResult, 1, 0, 1);
        assertHistory(agentResult, PaymentStatus.COMPLETED);
        assertAuditAndNotification(agentResult, "SUCCESS");
        assertEquals(2, SUBMITS.get());
        assertEquals(1, submitCount(agentResult));

        NEXT_OUTCOME.set("DEFINITIVELY_FAILED");
        var rejected = fixture(AccountRole.CUSTOMER, "200.00", "provider-decline");
        var rejectedResult = lifecycle.pay(command(rejected, "declined"), rejected.actor());
        assertEquals(PaymentUseCases.PaymentState.REFUNDED, rejectedResult.payment().state());
        assertEquals(money("200.00"), wallet.balance(rejected.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(rejected.walletId()).held());
        assertFinancialRows(rejectedResult, 0, 1, 0);
        assertHistory(rejectedResult, PaymentStatus.REFUNDED);
        assertAuditAndNotification(rejectedResult, "FAILURE");
        assertEquals(3, SUBMITS.get());
        assertEquals(1, submitCount(rejectedResult));

        NEXT_OUTCOME.set("DELAY_CONFIRMED");
        var delayed = fixture(AccountRole.CUSTOMER, "200.00", "provider-delayed");
        var delayedResult = lifecycle.pay(command(delayed, "timeout-then-status"), delayed.actor());
        assertEquals(PaymentUseCases.PaymentState.UNKNOWN, delayedResult.payment().state());
        assertEquals(money("100.00"), wallet.balance(delayed.walletId()).available());
        assertEquals(money("100.00"), wallet.balance(delayed.walletId()).held());
        assertFinancialRows(delayedResult, 0, 0, 0);
        assertEquals(0, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(delayedResult)));
        assertEquals(4, SUBMITS.get());
        assertEquals(1, submitCount(delayedResult), "a timed-out payment must never be submitted twice");

        testClock.setInstant(testClock.instant().plusSeconds(61));
        recoveryWorker.recoverDue();
        awaitState(delayedResult, PaymentStatus.COMPLETED);
        assertEquals(1, STATUS_READS.get());
        assertEquals(4, SUBMITS.get(), "status recovery must not submit a second payment");
        assertEquals(money("100.00"), wallet.balance(delayed.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(delayed.walletId()).held());
        assertFinancialRows(delayedResult, 1, 0, 0);
        assertHistory(delayedResult, PaymentStatus.COMPLETED);
        assertAuditAndNotification(delayedResult, "SUCCESS");

        NEXT_OUTCOME.set("CONFIRMED");
        var scheduled = fixture(AccountRole.CUSTOMER, "200.00", "scheduled-dispatch");
        var scheduledAdmission = admission.admit(command(scheduled, "scheduled-worker"), scheduled.actor());
        assertEquals(PaymentUseCases.PaymentState.FUNDS_HELD, scheduledAdmission.payment().state());
        awaitState(scheduledAdmission, PaymentStatus.COMPLETED);
        assertEquals(5, SUBMITS.get(), "enabled scheduler dispatches an unclaimed held payment once");
        awaitCount("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(scheduledAdmission), 1);
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(scheduledAdmission)));
        assertTrue(CLAIM_VISIBLE_AT_PROVIDER.stream().allMatch(Boolean::booleanValue),
                "provider request must see a committed SENT_TO_BILLER claim and correlation");
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive());
    }

    @Test
    void acceptedPaymentWaitsForCallbackAndRecoversUsingTheOriginalCorrelation() throws Exception {
        var observedAt = testClock.instant();
        NEXT_OUTCOME.set("PENDING");
        var fixture = fixture(AccountRole.CUSTOMER, "200.00", "async-acceptance");
        var command = command(fixture, "async-once");

        var accepted = lifecycle.pay(command, fixture.actor());

        assertEquals(PaymentUseCases.PaymentState.SENT_TO_BILLER, accepted.payment().state());
        var id = paymentId(accepted);
        var reference = accepted.payment().reference();
        var acceptance = new PaymentUseCases.OutcomeEvidence(reference, "ElectroCo",
                PaymentUseCases.EvidenceSource.BILLER_SUBMISSION, PaymentUseCases.EvidenceKind.PENDING,
                "pending", java.util.Optional.of("provider-evidence-" + reference.value()),
                observedAt.plusSeconds(1), fixture.actor().correlationId(), java.util.Optional.empty());
        assertEquals(PaymentUseCases.OutcomeDisposition.NO_CHANGE, outcomes.apply(acceptance).disposition());
        assertEquals(1, count("SELECT count(*) FROM audit_log_entries WHERE action = 'PAYMENT_PROVIDER_ACCEPTED' "
                + "AND object_reference = ?", "provider-evidence-" + reference.value()));
        assertEquals(List.of(120L, 360L, 960L), jdbc.queryForList(
                "SELECT extract(epoch FROM due_at - CAST(? AS timestamptz))::bigint "
                + "FROM status_inquiry_attempts WHERE payment_id = ? ORDER BY attempt_no",
                Long.class, observedAt.atOffset(ZoneOffset.UTC), id));
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());
        assertFinancialRows(accepted, 0, 0, 0);

        testClock.setInstant(observedAt.plusSeconds(119));
        recoveryWorker.recoverDue();
        assertEquals(0, statusCount(accepted));
        testClock.setInstant(observedAt.plusSeconds(121));
        recoveryWorker.recoverStaleDispatches();
        assertFalse(recovery.moveStaleDispatchToUnknown(id));
        recoveryWorker.recoverDue();
        awaitCount("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ? AND outcome = 'PENDING'", id, 1);
        assertEquals(PaymentStatus.SENT_TO_BILLER, payments.findById(id).orElseThrow().status());
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).held());

        var pendingResponse = JSON.readTree(PROVIDER_RESULTS.get(reference.value()));
        var operationData = pendingResponse.path("operationData").toString();
        PROVIDER_RESULTS.put(reference.value(), paymentResponse("CONFIRMED", reference.value(), operationData));
        testClock.setInstant(observedAt.plusSeconds(361));
        recoveryWorker.recoverDue();
        awaitState(accepted, PaymentStatus.COMPLETED);
        assertEquals(2, statusCount(accepted));
        assertEquals(PaymentUseCases.PaymentState.COMPLETED, lifecycle.pay(command, fixture.actor()).payment().state());
        assertEquals(1, submitCount(accepted));
        assertFinancialRows(accepted, 1, 0, 0);
        assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD, PaymentStatus.SENT_TO_BILLER,
                PaymentStatus.COMPLETED), history.findByIdPaymentIdOrderByIdSequenceNoAsc(id)
                        .stream().map(PaymentStatusHistoryEntity::toStatus).toList());
    }

    @Test
    void expiredAsyncClaimIsConsumedAndRecoveryResolvesFailureWithoutRedispatch() throws Exception {
        var observedAt = testClock.instant();
        NEXT_OUTCOME.set("PENDING");
        var fixture = fixture(AccountRole.CUSTOMER, "200.00", "async-failure");
        var accepted = lifecycle.pay(command(fixture, "async-expired-claim"), fixture.actor());
        var id = paymentId(accepted);
        var reference = accepted.payment().reference();
        var attemptOne = new StatusInquiryAttemptEntity.Id(id, 1);

        // Persist the lease a worker would have left behind after stopping before the inquiry.
        jdbc.update("UPDATE status_inquiry_attempts SET started_at = due_at, "
                + "lease_until = due_at + interval '3 minutes' WHERE payment_id = ? AND attempt_no = 1", id);
        testClock.setInstant(observedAt.plusSeconds(299));
        recoveryWorker.recoverDue();
        assertEquals(0, statusCount(accepted));
        assertTrue(recovery.claim(attemptOne).isEmpty());

        testClock.setInstant(observedAt.plusSeconds(301));
        recoveryWorker.recoverDue();
        awaitCount("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id = ? "
                + "AND reason_code = 'INQUIRY_CLAIM_EXPIRED'", id, 1);
        assertEquals(0, statusCount(accepted));

        var operationData = JSON.readTree(PROVIDER_RESULTS.get(reference.value())).path("operationData").toString();
        PROVIDER_RESULTS.put(reference.value(), paymentResponse("DEFINITIVELY_FAILED", reference.value(),
                operationData));
        testClock.setInstant(observedAt.plusSeconds(361));
        recoveryWorker.recoverDue();
        awaitState(accepted, PaymentStatus.REFUNDED);
        assertEquals(1, statusCount(accepted));
        assertEquals(1, submitCount(accepted));
        assertFinancialRows(accepted, 0, 1, 0);
        assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD, PaymentStatus.SENT_TO_BILLER,
                PaymentStatus.FAILED, PaymentStatus.REFUNDED), history.findByIdPaymentIdOrderByIdSequenceNoAsc(id)
                        .stream().map(PaymentStatusHistoryEntity::toStatus).toList());
        assertEquals(money("200.00"), wallet.balance(fixture.walletId()).available());
    }

    private Fixture fixture(AccountRole role, String funds, String meter) {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, "+201000" + PHONE.incrementAndGet(), "Lifecycle Test",
                role, com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC));
        var walletId = new WalletId(UUID.randomUUID());
        wallets.saveAndFlush(new WalletEntity(walletId.value(), accountId.value()));
        ledgerAccounts.saveAllAndFlush(List.of(
                new LedgerAccountEntity(UUID.randomUUID(), walletId.value(), LedgerAccountEntity.Kind.AVAILABLE),
                new LedgerAccountEntity(UUID.randomUUID(), walletId.value(), LedgerAccountEntity.Kind.HELD)));
        seedFunds(walletId, funds);

        var existingBiller = jdbc.query("SELECT biller_id FROM billers WHERE code = 'ElectroCo'",
                result -> result.next() ? result.getObject(1, UUID.class) : null);
        var billerId = existingBiller == null ? UUID.randomUUID() : existingBiller;
        if (existingBiller == null) {
            jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, 'ElectroCo', 'ElectroCo')",
                    billerId);
        }
        var serviceId = UUID.randomUUID();
        var providerServiceCode = "electricity-" + serviceId;
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, ?, 'Electricity')", serviceId, billerId, providerServiceCode);
        var quoteId = UUID.randomUUID();
        var now = testClock.instant();
        var quote = new PaymentQuoteEntity(quoteId, accountId.value(), serviceId, billerId, "ElectroCo",
                providerServiceCode, Map.of("meterNumber", meter), money("97.50"), money("2.50"), money("100.00"),
                LocalDate.ofInstant(now, ZoneId.of("Africa/Cairo")), "fee-evidence", "provider-quote-evidence",
                now.minusSeconds(1), now.plusSeconds(300));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            quotes.insert(quote);
            entities.flush();
        });
        return new Fixture(accountId, walletId, quoteId,
                new Authenticated(accountId, role, new CorrelationId(UUID.randomUUID())));
    }

    private void seedFunds(WalletId walletId, String amountValue) {
        var clearing = ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null,
                LedgerAccountEntity.Kind.CARD_CLEARING, "LIFECYCLE_CLEARING." + UUID.randomUUID()));
        var available = ledgerAccounts.findByWalletIdAndKind(walletId.value(), LedgerAccountEntity.Kind.AVAILABLE)
                .orElseThrow();
        var movementId = UUID.randomUUID();
        var amount = new BigDecimal(amountValue);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var topUpId = UUID.randomUUID();
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, "
                    + "status) VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')", topUpId, walletId.value(),
                    "lifecycle-seed-" + topUpId, amount);
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movementId, "lifecycle-seed:" + movementId,
                    walletId.value(), topUpId);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movementId, clearing.id(), amount.negate(), movementId,
                    available.id(), amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movementId);
        });
    }

    private PayCommand command(Fixture fixture, String key) {
        return new PayCommand(new PaymentUseCases.QuoteId(fixture.quoteId()), key);
    }

    private void assertCustomerFinalEffects(Fixture fixture, PayResult result, String terminalStatus,
            String movementKind, String notificationOutcome) {
        assertEquals(money("100.00"), wallet.balance(fixture.walletId()).available());
        assertEquals(money("0.00"), wallet.balance(fixture.walletId()).held());
        assertFinancialRows(result, 1, 0, 0);
        assertHistory(result, PaymentStatus.valueOf(terminalStatus));
        assertAuditAndNotification(result, notificationOutcome);
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = ?",
                paymentId(result), movementKind));
    }

    private void assertFinancialRows(PayResult result, int captures, int releases, int commissions) {
        var id = paymentId(result);
        assertEquals(captures, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                id));
        assertEquals(releases, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'",
                id));
        assertEquals(commissions, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? "
                + "AND kind = 'COMMISSION'", id));
        assertEquals(0, jdbc.queryForObject("SELECT COALESCE(sum(le.signed_amount), 0) FROM ledger_entries le "
                + "JOIN financial_movements fm USING (movement_id) WHERE fm.payment_id = ?", BigDecimal.class, id)
                .compareTo(BigDecimal.ZERO));
    }

    private void assertHistory(PayResult result, PaymentStatus terminal) {
        var id = paymentId(result);
        var states = history.findByIdPaymentIdOrderByIdSequenceNoAsc(id).stream()
                .map(PaymentStatusHistoryEntity::toStatus).toList();
        var expected = new java.util.ArrayList<>(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD,
                PaymentStatus.SENT_TO_BILLER));
        if (states.contains(PaymentStatus.UNKNOWN)) {
            expected.add(PaymentStatus.UNKNOWN);
        }
        if (terminal == PaymentStatus.REFUNDED) {
            expected.add(PaymentStatus.FAILED);
            expected.add(PaymentStatus.REFUNDED);
        } else {
            expected.add(terminal);
        }
        assertEquals(expected, states);
    }

    private void assertAuditAndNotification(PayResult result, String expectedOutcome) {
        var id = paymentId(result);
        assertTrue(count("SELECT count(*) FROM audit_log_entries WHERE source_module = 'PAYMENT' "
                + "AND object_reference = ?", id.toString()) >= 4);
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ? "
                + "AND outcome = ?", id, expectedOutcome));
        assertEquals(2, count("SELECT count(*) FROM notification_deliveries WHERE payment_id = ? "
                + "AND outcome = ?", id, expectedOutcome));
    }

    private void awaitState(PayResult payment, PaymentStatus expected) throws InterruptedException {
        var id = paymentId(payment);
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (payments.findById(id).orElseThrow().status() == expected) {
                return;
            }
            Thread.sleep(25);
        }
        assertEquals(expected, payments.findById(id).orElseThrow().status());
    }

    private void awaitCount(String sql, Object value, int expected) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (count(sql, value) == expected) {
                return;
            }
            Thread.sleep(25);
        }
        assertEquals(expected, count(sql, value));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private static UUID paymentId(PayResult result) {
        return UUID.fromString(result.payment().reference().value().substring(4));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }

    private record Fixture(AccountId accountId, WalletId walletId, UUID quoteId, Authenticated actor) {
    }

    private static synchronized void ensureProvider() {
        if (provider != null) {
            return;
        }
        try {
            provider = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            provider.setExecutor(Executors.newCachedThreadPool(task -> {
                var thread = new Thread(task, "lifecycle-provider-mock");
                thread.setDaemon(true);
                return thread;
            }));
            provider.createContext("/", PaymentLifecycleIT::handleProviderRequest);
            provider.start();
        } catch (IOException failure) {
            throw new IllegalStateException("Could not start deterministic provider mock", failure);
        }
    }

    private static void handleProviderRequest(HttpExchange exchange) throws IOException {
        try (exchange) {
            var path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod())) {
                STATUS_READS.incrementAndGet();
                var correlation = path.substring(path.lastIndexOf('/') + 1);
                STATUS_READS_BY_CORRELATION.merge(correlation, 1, Integer::sum);
                var body = PROVIDER_RESULTS.get(correlation);
                write(exchange, body == null ? 404 : 200,
                        body == null ? "{\"reasonCode\":\"status-not-found\"}" : body);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod()) || !"/v1/payments".equals(path)) {
                write(exchange, 404, "{}");
                return;
            }
            SUBMITS.incrementAndGet();
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            var correlation = request.path("correlation").asText();
            SUBMIT_CORRELATIONS.add(correlation);
            var operationData = paymentData(request);
            var next = NEXT_OUTCOME.get();
            var outcome = "DELAY_CONFIRMED".equals(next) ? "CONFIRMED" : next;
            var body = paymentResponse(outcome, correlation, operationData);
            PROVIDER_RESULTS.put(correlation, body);
            CLAIM_VISIBLE_AT_PROVIDER.add(dispatchClaimIsCommitted(correlation));
            if ("DELAY_CONFIRMED".equals(next)) {
                try {
                Thread.sleep(1600);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            write(exchange, 200, body);
        } catch (RuntimeException failure) {
            write(exchange, 500, "{}");
        }
    }

    private static String paymentResponse(String outcome, String correlation, String operationData) {
        var reason = switch (outcome) {
            case "CONFIRMED" -> "confirmed";
            case "DEFINITIVELY_FAILED" -> "biller-declined";
            default -> "pending";
        };
        var receipt = "CONFIRMED".equals(outcome) ? "\"receiptReference\":\"receipt-" + correlation + "\"," : "";
        return "{\"outcome\":\"" + outcome + "\",\"correlation\":\"" + correlation
                + "\",\"reasonCode\":\"" + reason + "\"," + receipt + "\"operationData\":"
                + operationData + ",\"evidence\":{\"reference\":\"provider-evidence-" + correlation
                + "\",\"operation\":\"PAYMENT\",\"correlation\":\"" + correlation
                + "\",\"result\":\"" + outcome + "\",\"operationData\":" + operationData + "}}";
    }

    private static String paymentData(JsonNode request) {
        return "{\"providerServiceCode\":\"" + request.path("providerServiceCode").asText()
                + "\",\"meterNumber\":\"" + request.path("meterNumber").asText()
                + "\",\"principal\":\"" + request.path("principal").asText()
                + "\",\"quotedEvidenceReference\":\"" + request.path("quotedEvidenceReference").asText()
                + "\"}";
    }

    private static int statusCount(PayResult payment) {
        return STATUS_READS_BY_CORRELATION.getOrDefault(payment.payment().reference().value(), 0);
    }

    private static long submitCount(PayResult payment) {
        var correlation = payment.payment().reference().value();
        return SUBMIT_CORRELATIONS.stream().filter(correlation::equals).count();
    }

    private static boolean dispatchClaimIsCommitted(String correlation) {
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
                var statement = connection.prepareStatement("SELECT status = 'SENT_TO_BILLER' "
                        + "AND provider_correlation = ? FROM payments WHERE public_reference = ?")) {
            statement.setString(1, correlation);
            statement.setString(2, correlation);
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getBoolean(1);
            }
        } catch (Exception failure) {
            return false;
        }
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        } catch (IOException ignored) {
            // The deterministic timeout scenario intentionally outlives the client's request deadline.
        }
    }
}
