package com.paylink.paylink.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationCommand;
import com.paylink.paylink.reconciliation.application.ReportRequests;
import com.paylink.paylink.settlement.api.SettlementPort;
import com.paylink.paylink.settlement.api.SettlementPort.ImportCommand;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementRecordInput;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "paylink.broker.enabled=true", "paylink.notifications.dispatch-enabled=true"})
class RabbitWorkIT {
    private static final String PASSWORD = UUID.randomUUID().toString();
    @Container
    static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:17");
    @Container
    static final GenericContainer<?> BROKER = new GenericContainer<>("rabbitmq:4-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "paylink").withEnv("RABBITMQ_DEFAULT_PASS", PASSWORD)
            .withExposedPorts(5672);

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("paylink.broker.host", BROKER::getHost);
        registry.add("paylink.broker.port", BROKER::getFirstMappedPort);
        registry.add("paylink.broker.username", () -> "paylink");
        registry.add("paylink.broker.password", () -> PASSWORD);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private WorkTransactions work;
    @Autowired private SettlementPort settlement;
    @Autowired private ReportRequests requests;

    @Test
    void rollbackOutageRecoveryRedeliveryAndReportOnlyReconciliation() throws Exception {
        var notice = new PaymentOutcomeEvent(UUID.randomUUID(), new PaymentId(UUID.randomUUID()),
                new PaymentReference("PAY-" + UUID.randomUUID()), new AccountId(UUID.randomUUID()),
                PaymentOutcomeEvent.Outcome.SUCCESS, new Money(new BigDecimal("102.50"), Currency.getInstance("EGP")),
                Optional.empty(), Instant.now(), new CorrelationId(UUID.randomUUID()));
        var actor = new SystemActor("SETTLEMENT", notice.correlationId());
        var row = new SettlementRecordInput(1, Optional.of(notice.reference()), Optional.empty(), Optional.empty(),
                new BigDecimal("100.00"), Currency.getInstance("EGP"));
        var file = settlement.importFile(new ImportCommand("ElectroCo", "mock", "day1", new byte[]{1},
                List.of(row)), actor);
        var report = new ReconciliationCommand("ElectroCo", "batch1", Instant.EPOCH, Instant.now(),
                List.of(file.fileId()), Set.of(PaymentState.COMPLETED));
        transactions.executeWithoutResult(tx -> {
            events.publishEvent(notice);
            requests.enqueue(report);
            tx.setRollbackOnly();
        });
        assertEquals(0, count("work_outbox"));
        assertEquals(0, count("notification_deliveries"));
        assertEquals(0, BROKER.execInContainer("rabbitmqctl", "stop_app").getExitCode());
        transactions.executeWithoutResult(tx -> events.publishEvent(notice));
        var reportId = requests.enqueue(report);
        assertEquals(2, count("notification_deliveries where not ready"));
        assertEquals(2, count("work_outbox where consumed_at is null"));
        assertEquals(0, count("reconciliation_runs"));
        assertEquals(0, BROKER.execInContainer("rabbitmqctl", "start_app").getExitCode());
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(70);
        while (System.nanoTime() < deadline && (count("work_outbox where consumed_at is null") != 0
                || count("notification_deliveries where delivery_state='SENT'") != 2)) {
            Thread.sleep(200);
        }
        assertEquals(2, count("work_outbox where consumed_at is not null"));
        work.receive(new WorkTransactions.Work(notice.eventId(), "notifications"));
        work.receive(new WorkTransactions.Work(reportId, "reconciliation"));
        assertEquals(2, count("notification_deliveries where delivery_state='SENT'"));
        assertEquals(2, count("notification_delivery_attempts"));
        assertEquals(1, count("reconciliation_runs"));
        assertEquals(1, count("reconciliation_results where finding_kind='UNMATCHED_SETTLEMENT'"));
        assertEquals(0, count("payments"));
        assertEquals(0, count("financial_movements"));
        assertEquals(2, count("work_outbox where attempts > 0"));
    }

    private int count(String tableAndFilter) {
        return jdbc.queryForObject("SELECT count(*) FROM " + tableAndFilter, Integer.class);
    }
}
