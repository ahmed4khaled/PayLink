package com.paylink.paylink.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentReconciliationPort;
import com.paylink.paylink.payments.api.PaymentReconciliationPort.PaymentSnapshot;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.infrastructure.PaymentReconciliationAdapter;
import com.paylink.paylink.reconciliation.api.ReconciliationPort;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.FindingKind;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationCommand;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.RunDisposition;
import com.paylink.paylink.reconciliation.application.ReconciliationService;
import com.paylink.paylink.settlement.api.SettlementPort;
import com.paylink.paylink.settlement.api.SettlementPort.ImportCommand;
import com.paylink.paylink.settlement.api.SettlementPort.ImportDisposition;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementRecordInput;
import com.paylink.paylink.settlement.application.SettlementService;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(ReconciliationPersistenceIT.TestPaymentsConfiguration.class)
class ReconciliationPersistenceIT {
    private static final Instant FROM = Instant.parse("2026-12-17T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-18T00:00:00Z");
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Set<PaymentState> STATES = Set.of(
            PaymentState.SENT_TO_BILLER, PaymentState.UNKNOWN, PaymentState.COMPLETED, PaymentState.FAILED);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SettlementService settlement;

    @Autowired
    private ReconciliationService reconciliation;

    @Autowired
    private FakePayments payments;

    @Autowired
    private PaymentReconciliationAdapter paymentSnapshots;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void fileImportIsAppendOnlyIdempotentAndPreservesConflictingSourceEvidence() {
        var sourceIdentity = unique("source");
        var command = importCommand(sourceIdentity, new byte[] {1, 2, 3},
                row(1, "payment-1", "correlation-1", "10.00", "EGP"));

        var accepted = settlement.importFile(command, actor());
        var duplicate = settlement.importFile(command, actor());
        var conflict = settlement.importFile(importCommand(sourceIdentity, new byte[] {4, 5, 6},
                row(1, "payment-1", "correlation-1", "11.00", "EGP")), actor());

        assertEquals(ImportDisposition.ACCEPTED, accepted.disposition());
        assertEquals(ImportDisposition.DUPLICATE, duplicate.disposition());
        assertEquals(accepted.fileId(), duplicate.fileId());
        assertEquals(ImportDisposition.CONFLICT, conflict.disposition());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM settlement_files WHERE file_id = ?", Integer.class, accepted.fileId().value()));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM settlement_records WHERE file_id = ?", Integer.class, accepted.fileId().value()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM settlement_file_conflicts
                WHERE existing_file_id = ? AND attempted_content = ?::bytea
                """, Integer.class, accepted.fileId().value(), new byte[] {4, 5, 6}));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM settlement_files
                WHERE file_id = ? AND raw_content = ?::bytea
                """, Integer.class, accepted.fileId().value(), new byte[] {1, 2, 3}));
        assertEquals(new BigDecimal("10.000000000000000000"), jdbc.queryForObject("""
                SELECT amount FROM settlement_records WHERE file_id = ?
                """, BigDecimal.class, accepted.fileId().value()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM audit_log_entries
                WHERE action = 'SETTLEMENT_FILE_DUPLICATE' AND object_reference = ?
                """, Integer.class, accepted.fileId().value().toString()));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "UPDATE settlement_records SET amount = 99 WHERE file_id = ?", accepted.fileId().value()));
    }

    @Test
    void concurrentSameFileIdentityKeepsOneAcceptedVersionAndRecordsTheOtherConflict() throws Exception {
        var sourceIdentity = unique("concurrent-source");
        var commands = List.of(
                importCommand(sourceIdentity, new byte[] {1}, row(1, "payment-a", null, "10.00", "EGP")),
                importCommand(sourceIdentity, new byte[] {2}, row(1, "payment-b", null, "20.00", "EGP")));
        var barrier = new CountDownLatch(2);
        var dispositions = new CopyOnWriteArrayList<ImportDisposition>();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (var command : commands) {
                futures.add(executor.submit(() -> {
                    barrier.countDown();
                    barrier.await(5, TimeUnit.SECONDS);
                    dispositions.add(settlement.importFile(command, actor()).disposition());
                    return null;
                }));
            }
            executor.shutdown();
            assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS));
            futures.forEach(ReconciliationPersistenceIT::await);
        }

        assertEquals(1, dispositions.stream().filter(value -> value == ImportDisposition.ACCEPTED).count());
        assertEquals(1, dispositions.stream().filter(value -> value == ImportDisposition.CONFLICT).count());
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM settlement_files WHERE source_identity = ?
                """, Integer.class, sourceIdentity));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM settlement_file_conflicts WHERE source_identity = ?
                """, Integer.class, sourceIdentity));
    }

    @Test
    void reconciliationPersistsExactDiscrepancyAndMissingFindingsAndReplaysWithoutOverwrite() {
        var file = settlement.importFile(importCommand(unique("report-source"), new byte[] {7},
                row(1, "payment-1", "correlation-1", "10.00", "EGP"),
                row(2, null, "unknown-correlation", "15.00", "EGP"),
                row(3, "payment-3", "wrong-correlation", "20.00", "EGP")), actor());
        payments.set(List.of(
                payment("payment-1", "correlation-1", "10.00", PaymentState.SENT_TO_BILLER),
                payment("payment-2", "correlation-2", "12.00", PaymentState.UNKNOWN),
                payment("payment-3", "correlation-3", "20.00", PaymentState.COMPLETED)));
        var command = runCommand(unique("run"), List.of(file.fileId()));

        var created = reconciliation.reconcile(command, actor());
        var repeated = reconciliation.reconcile(command, actor());

        assertEquals(RunDisposition.CREATED, created.disposition());
        assertEquals(RunDisposition.DUPLICATE, repeated.disposition());
        assertEquals(created.runId(), repeated.runId());
        assertEquals(Set.of(FindingKind.EXACT_MATCH, FindingKind.UNMATCHED_SETTLEMENT,
                        FindingKind.PROVIDER_REFERENCE_MISMATCH, FindingKind.MISSING_SETTLEMENT),
                created.findings().stream().map(ReconciliationPort.Finding::kind).collect(java.util.stream.Collectors.toSet()));
        assertEquals(created.findings(), repeated.findings());
        assertEquals(created.findings().size(), jdbc.queryForObject(
                "SELECT result_count FROM reconciliation_runs WHERE run_id = ?",
                Integer.class, created.runId().value()));
        assertEquals("RECONCILED", jdbc.queryForObject(
                "SELECT processing_status FROM settlement_files WHERE file_id = ?",
                String.class, file.fileId().value()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM reconciliation_run_conflicts WHERE existing_run_id = ?",
                Integer.class, created.runId().value()));
    }

    @Test
    void runKeyWithChangedSnapshotIsConflictAndDoesNotReplaceOriginalResults() {
        var file = settlement.importFile(importCommand(unique("conflict-source"), new byte[] {8},
                row(1, "payment-1", "correlation-1", "10.00", "EGP")), actor());
        var runKey = unique("conflict-run");
        var command = runCommand(runKey, List.of(file.fileId()));
        payments.set(List.of(payment("payment-1", "correlation-1", "10.00", PaymentState.SENT_TO_BILLER)));
        var first = reconciliation.reconcile(command, actor());
        payments.set(List.of(payment("payment-1", "correlation-1", "11.00", PaymentState.SENT_TO_BILLER)));
        var conflict = reconciliation.reconcile(command, actor());

        assertEquals(RunDisposition.CREATED, first.disposition());
        assertEquals(RunDisposition.CONFLICT, conflict.disposition());
        assertEquals(first.runId(), conflict.runId());
        assertEquals(first.findings(), conflict.findings());
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM reconciliation_run_conflicts
                WHERE existing_run_id = ? AND attempted_fingerprint <> (
                    SELECT run_fingerprint FROM reconciliation_runs WHERE run_id = ?)
                """, Integer.class, first.runId().value(), first.runId().value()));
    }

    @Test
    void concurrentSameRunKeyPersistsOnlyOneReport() throws Exception {
        var file = settlement.importFile(importCommand(unique("concurrent-run-source"), new byte[] {9},
                row(1, "payment-1", "correlation-1", "10.00", "EGP")), actor());
        payments.set(List.of(payment("payment-1", "correlation-1", "10.00", PaymentState.SENT_TO_BILLER)));
        var command = runCommand(unique("concurrent-run"), List.of(file.fileId()));
        var barrier = new CountDownLatch(2);
        var dispositions = new CopyOnWriteArrayList<RunDisposition>();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int index = 0; index < 2; index++) {
                futures.add(executor.submit(() -> {
                    barrier.countDown();
                    barrier.await(5, TimeUnit.SECONDS);
                    dispositions.add(reconciliation.reconcile(command, actor()).disposition());
                    return null;
                }));
            }
            executor.shutdown();
            assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS));
            futures.forEach(ReconciliationPersistenceIT::await);
        }

        assertEquals(1, dispositions.stream().filter(value -> value == RunDisposition.CREATED).count());
        assertEquals(1, dispositions.stream().filter(value -> value == RunDisposition.DUPLICATE).count());
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM reconciliation_runs WHERE run_key = ?
                """, Integer.class, command.runKey()));
    }

    @Test
    void paymentOwnedSnapshotAdapterReturnsStoredReferencesAndAdmissionTime() {
        var accountId = UUID.randomUUID();
        var walletId = UUID.randomUUID();
        var billerId = UUID.randomUUID();
        var serviceId = UUID.randomUUID();
        var quoteId = UUID.randomUUID();
        var paymentId = UUID.randomUUID();
        var publicReference = unique("snapshot-payment");
        var providerCorrelation = unique("snapshot-correlation");
        jdbc.update("""
                INSERT INTO accounts (account_id, normalized_phone, full_name, role)
                VALUES (?, ?, 'Snapshot Test Payer', 'CUSTOMER')
                """, accountId, "+201000000001");
        jdbc.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", walletId, accountId);
        jdbc.update("""
                INSERT INTO billers (biller_id, code, display_name) VALUES (?, 'ElectroCo', 'Snapshot Test')
                """, billerId);
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name)
                VALUES (?, ?, 'ELECTRIC', 'Snapshot Service')
                """, serviceId, billerId);
        jdbc.update("""
                INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code,
                    provider_service_code, subscriber_fields, principal, fee, total, pricing_business_date,
                    pricing_evidence_ref, inquiry_evidence_ref, expires_at)
                VALUES (?, ?, ?, ?, 'ElectroCo', 'ELECTRIC', '{"meter":"test"}', 42.50, 1.00, 43.50,
                    CURRENT_DATE, 'pricing-snapshot', 'inquiry-snapshot', CURRENT_TIMESTAMP + INTERVAL '5 minutes')
                """, quoteId, accountId, serviceId, billerId);
        jdbc.update("""
                INSERT INTO payments (payment_id, public_reference, payer_account_id, payer_wallet_id, quote_id,
                    biller_id, idempotency_key, status, provider_correlation)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'UNKNOWN', ?)
                """, paymentId, publicReference, accountId, walletId, quoteId, billerId, unique("idempotency"),
                providerCorrelation);
        var from = Instant.now().minusSeconds(10);
        var to = Instant.now().plusSeconds(10);

        var result = paymentSnapshots.findInWindow("ElectroCo", from, to, Set.of(PaymentState.UNKNOWN));

        assertEquals(1, result.size());
        assertEquals(publicReference, result.getFirst().reference().value());
        assertEquals(Optional.of(new ProviderCorrelation(providerCorrelation)),
                result.getFirst().providerCorrelation());
        assertEquals(PaymentState.UNKNOWN, result.getFirst().state());
        assertEquals(new BigDecimal("42.50"), result.getFirst().providerAmount());
        assertEquals(EGP, result.getFirst().currency());
        assertTrue(!result.getFirst().admittedAt().isBefore(from));
        assertTrue(result.getFirst().admittedAt().isBefore(to));
    }

    private ImportCommand importCommand(String sourceIdentity, byte[] content, SettlementRecordInput... records) {
        return new ImportCommand("ElectroCo", "bank-feed", sourceIdentity, content, List.of(records));
    }

    private static SettlementRecordInput row(int number, String paymentReference, String correlation,
            String amount, String currency) {
        return new SettlementRecordInput(number,
                Optional.ofNullable(paymentReference).map(PaymentReference::new),
                Optional.ofNullable(correlation).map(ProviderCorrelation::new), Optional.empty(),
                new BigDecimal(amount), Currency.getInstance(currency));
    }

    private static PaymentSnapshot payment(String reference, String correlation, String amount, PaymentState state) {
        return new PaymentSnapshot(new PaymentReference(reference), "ElectroCo",
                Optional.of(new ProviderCorrelation(correlation)), state, new BigDecimal(amount), EGP,
                Instant.parse("2026-12-17T12:00:00Z"));
    }

    private ReconciliationCommand runCommand(String key, List<SettlementFileId> files) {
        return new ReconciliationCommand("ElectroCo", key, FROM, TO, files, STATES);
    }

    private static void await(java.util.concurrent.Future<?> future) {
        try {
            future.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent test operation was interrupted", exception);
        } catch (java.util.concurrent.ExecutionException exception) {
            throw new IllegalStateException("Concurrent test operation failed", exception.getCause());
        }
    }

    private static SystemActor actor() {
        return new SystemActor("reconciliation-test", new CorrelationId(UUID.randomUUID()));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestPaymentsConfiguration {
        @Bean
        @Primary
        FakePayments paymentReconciliationPort() {
            return new FakePayments();
        }
    }

    static class FakePayments implements PaymentReconciliationPort {
        private final AtomicReference<List<PaymentSnapshot>> snapshots = new AtomicReference<>(List.of());

        void set(List<PaymentSnapshot> values) {
            snapshots.set(List.copyOf(values));
        }

        @Override
        public List<PaymentSnapshot> findInWindow(String providerCode, Instant fromInclusive, Instant toExclusive,
                Set<PaymentState> includedStates) {
            return snapshots.get();
        }
    }
}
