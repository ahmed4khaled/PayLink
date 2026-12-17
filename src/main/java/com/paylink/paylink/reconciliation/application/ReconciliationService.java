package com.paylink.paylink.reconciliation.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentReconciliationPort;
import com.paylink.paylink.payments.api.PaymentReconciliationPort.PaymentSnapshot;
import com.paylink.paylink.reconciliation.api.ReconciliationPort;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.Finding;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.FindingKind;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationCommand;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationResult;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationRunId;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.RunDisposition;
import com.paylink.paylink.reconciliation.domain.ReconciliationMatcher;
import com.paylink.paylink.shared.ContentFingerprint;
import com.paylink.paylink.settlement.api.SettlementEvidencePort;
import com.paylink.paylink.settlement.api.SettlementPort.FileEvidence;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconciliationService implements ReconciliationPort {
    private static final String INSERT_RUN = """
            INSERT INTO reconciliation_runs
                (run_id, provider_code, run_key, run_fingerprint, from_inclusive, to_exclusive,
                 result_count, completed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (provider_code, run_key) DO NOTHING
            """;

    private final JdbcTemplate jdbc;
    private final SettlementEvidencePort settlement;
    private final PaymentReconciliationPort payments;
    private final AuditPort audit;
    private final Clock clock;
    private final ReconciliationMatcher matcher = new ReconciliationMatcher();

    public ReconciliationService(JdbcTemplate jdbc, SettlementEvidencePort settlement,
            PaymentReconciliationPort payments, AuditPort audit, Clock clock) {
        this.jdbc = jdbc;
        this.settlement = settlement;
        this.payments = payments;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ReconciliationResult reconcile(ReconciliationCommand command, ActorContext actor) {
        var files = command.fileIds().stream()
                .sorted(Comparator.comparing(fileId -> fileId.value().toString()))
                .map(fileId -> settlement.getFile(fileId, command.providerCode()))
                .toList();
        var snapshots = payments.findInWindow(command.providerCode(), command.fromInclusive(),
                command.toExclusive(), command.includedPaymentStates());
        validatePaymentSnapshots(command, snapshots);
        var findings = matcher.match(files, snapshots).stream()
                .sorted(Comparator.comparing(Finding::findingKey))
                .toList();
        var fingerprint = fingerprint(command, files, snapshots);
        var runId = UUID.randomUUID();
        var inserted = jdbc.update(INSERT_RUN, runId, command.providerCode(), command.runKey(),
                fingerprint, command.fromInclusive().atOffset(ZoneOffset.UTC),
                command.toExclusive().atOffset(ZoneOffset.UTC), findings.size(),
                clock.instant().atOffset(ZoneOffset.UTC));

        if (inserted == 0) {
            var existing = jdbc.queryForObject("""
                    SELECT run_id, run_fingerprint FROM reconciliation_runs
                    WHERE provider_code = ? AND run_key = ?
                    """, (rs, rowNum) -> new ExistingRun(rs.getObject("run_id", UUID.class),
                    rs.getString("run_fingerprint").trim()), command.providerCode(), command.runKey());
            if (fingerprint.equals(existing.fingerprint())) {
                return new ReconciliationResult(new ReconciliationRunId(existing.id()),
                        RunDisposition.DUPLICATE, loadFindings(existing.id()));
            }
            jdbc.update("""
                    INSERT INTO reconciliation_run_conflicts
                        (conflict_id, provider_code, run_key, existing_run_id, attempted_fingerprint)
                    VALUES (?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), command.providerCode(), command.runKey(),
                    existing.id(), fingerprint);
            audit.append(new AuditFact(UUID.randomUUID(), actor, "RECONCILIATION_RUN_CONFLICT",
                    "RUN_KEY_CONTENT_CHANGED", clock.instant(), "RECONCILIATION", command.runKey(),
                    Optional.empty()));
            return new ReconciliationResult(new ReconciliationRunId(existing.id()),
                    RunDisposition.CONFLICT, loadFindings(existing.id()));
        }

        findings.forEach(finding -> insertFinding(runId, finding));
        settlement.markReconciled(command.fileIds());
        audit.append(new AuditFact(runAuditId(runId), actor, "RECONCILIATION_COMPLETED",
                "EVIDENCE_COMPARED_WITHOUT_RESOLUTION", clock.instant(), "RECONCILIATION",
                command.runKey(), Optional.empty()));
        return new ReconciliationResult(new ReconciliationRunId(runId), RunDisposition.CREATED, findings);
    }

    private static void validatePaymentSnapshots(ReconciliationCommand command,
            List<PaymentSnapshot> snapshots) {
        var references = new java.util.HashSet<String>();
        for (var payment : snapshots) {
            if (!payment.providerCode().equals(command.providerCode())
                    || payment.admittedAt().isBefore(command.fromInclusive())
                    || !payment.admittedAt().isBefore(command.toExclusive())
                    || !command.includedPaymentStates().contains(payment.state())
                    || !references.add(payment.reference().value())) {
                throw new IllegalStateException("Payment reconciliation port returned an invalid snapshot");
            }
        }
    }

    private void insertFinding(UUID runId, Finding finding) {
        jdbc.update("""
                INSERT INTO reconciliation_results
                    (result_id, run_id, finding_key, finding_kind, file_id, settlement_record_id,
                     payment_reference, provider_correlation, settlement_amount, settlement_currency,
                     expected_amount, expected_currency)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), runId, finding.findingKey(), finding.kind().name(),
                finding.fileId() == null ? null : finding.fileId().value(), finding.settlementRecordId(),
                finding.paymentReference(), finding.providerCorrelation(),
                decimal(finding.settlementAmount()), finding.settlementCurrency(),
                decimal(finding.expectedAmount()), finding.expectedCurrency());
    }

    private List<Finding> loadFindings(UUID runId) {
        return jdbc.query("""
                SELECT finding_key, finding_kind, file_id, settlement_record_id, payment_reference,
                       provider_correlation, settlement_amount, settlement_currency,
                       expected_amount, expected_currency
                FROM reconciliation_results WHERE run_id = ? ORDER BY finding_key
                """, (rs, rowNum) -> new Finding(FindingKind.valueOf(rs.getString("finding_kind")),
                rs.getString("finding_key"),
                Optional.ofNullable(rs.getObject("file_id", UUID.class)).map(SettlementFileId::new).orElse(null),
                rs.getObject("settlement_record_id", UUID.class),
                rs.getString("payment_reference"), rs.getString("provider_correlation"),
                decimalString(rs.getBigDecimal("settlement_amount")), trimNullable(rs.getString("settlement_currency")),
                decimalString(rs.getBigDecimal("expected_amount")), trimNullable(rs.getString("expected_currency"))),
                runId);
    }

    private static String fingerprint(ReconciliationCommand command, List<FileEvidence> files,
            List<PaymentSnapshot> snapshots) {
        var digest = ContentFingerprint.sha256();
        ContentFingerprint.update(digest, command.providerCode());
        ContentFingerprint.update(digest, command.runKey());
        ContentFingerprint.update(digest, command.fromInclusive().toString());
        ContentFingerprint.update(digest, command.toExclusive().toString());
        command.includedPaymentStates().stream().map(Enum::name).sorted()
                .forEach(value -> ContentFingerprint.update(digest, value));
        files.stream().sorted(Comparator.comparing(file -> file.fileId().value().toString()))
                .forEach(file -> {
                    ContentFingerprint.update(digest, file.fileId().value().toString());
                    ContentFingerprint.update(digest, file.contentFingerprint());
                });
        snapshots.stream().sorted(Comparator.comparing(payment -> payment.reference().value()))
                .forEach(payment -> {
                    ContentFingerprint.update(digest, payment.reference().value());
                    ContentFingerprint.update(digest, payment.providerCode());
                    ContentFingerprint.updateOptional(digest, payment.providerCorrelation()
                            .map(ProviderCorrelation::value).orElse(null));
                    ContentFingerprint.update(digest, payment.state().name());
                    ContentFingerprint.update(digest, payment.providerAmount().toPlainString());
                    ContentFingerprint.update(digest, payment.currency().getCurrencyCode());
                    ContentFingerprint.update(digest, payment.admittedAt().toString());
                });
        return ContentFingerprint.finish(digest);
    }

    private static java.math.BigDecimal decimal(String value) {
        return value == null ? null : new java.math.BigDecimal(value);
    }

    private static String decimalString(java.math.BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static String trimNullable(String value) {
        return value == null ? null : value.trim();
    }

    private static UUID runAuditId(UUID runId) {
        return UUID.nameUUIDFromBytes(("reconciliation-run:" + runId)
                .getBytes(StandardCharsets.UTF_8));
    }

    private record ExistingRun(UUID id, String fingerprint) {
    }
}
