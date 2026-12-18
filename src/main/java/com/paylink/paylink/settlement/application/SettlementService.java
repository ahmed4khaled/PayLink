package com.paylink.paylink.settlement.application;

import java.time.Clock;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.ContentFingerprint;
import com.paylink.paylink.settlement.api.SettlementPort;
import com.paylink.paylink.settlement.api.SettlementPort.FileEvidence;
import com.paylink.paylink.settlement.api.SettlementPort.ImportCommand;
import com.paylink.paylink.settlement.api.SettlementPort.ImportDisposition;
import com.paylink.paylink.settlement.api.SettlementPort.ImportResult;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementRecordInput;
import com.paylink.paylink.settlement.api.SettlementPort.StoredSettlementRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class SettlementService implements SettlementPort {
    private static final String INSERT_FILE = """
            INSERT INTO settlement_files
                (file_id, provider_code, source_system, source_identity, raw_content,
                 raw_content_hash, content_fingerprint, record_count)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (provider_code, source_system, source_identity) DO NOTHING
            """;

    private final JdbcTemplate jdbc;
    private final AuditPort audit;
    private final Clock clock;

    public SettlementService(JdbcTemplate jdbc, AuditPort audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ImportResult importFile(ImportCommand command, ActorContext actor) {
        var content = command.originalContent();
        var rawHash = hash(content);
        var fingerprint = fingerprint(command, content);
        var fileId = UUID.randomUUID();
        var inserted = jdbc.update(INSERT_FILE, fileId, command.providerCode(), command.sourceSystem(),
                command.sourceIdentity(), content, rawHash, fingerprint, command.records().size());

        if (inserted == 0) {
            var existing = jdbc.queryForObject("""
                    SELECT file_id, content_fingerprint, record_count
                    FROM settlement_files
                    WHERE provider_code = ? AND source_system = ? AND source_identity = ?
                    """, (rs, rowNum) -> new ExistingFile(rs.getObject("file_id", UUID.class),
                    rs.getString("content_fingerprint").trim(), rs.getInt("record_count")),
                    command.providerCode(), command.sourceSystem(), command.sourceIdentity());
            if (fingerprint.equals(existing.fingerprint())) {
                audit.append(new AuditFact(UUID.randomUUID(), actor, "SETTLEMENT_FILE_DUPLICATE",
                        "IDENTICAL_SOURCE_DELIVERY", clock.instant(), "RECONCILIATION",
                        existing.id().toString(), Optional.empty()));
                return new ImportResult(new SettlementFileId(existing.id()), ImportDisposition.DUPLICATE,
                        existing.recordCount());
            }
            jdbc.update("""
                    INSERT INTO settlement_file_conflicts
                        (conflict_id, provider_code, source_system, source_identity, existing_file_id,
                         attempted_content, attempted_content_fingerprint)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), command.providerCode(), command.sourceSystem(),
                    command.sourceIdentity(), existing.id(), content, fingerprint);
            audit.append(new AuditFact(UUID.randomUUID(), actor, "SETTLEMENT_FILE_CONFLICT",
                    "SOURCE_IDENTITY_CONTENT_CHANGED", clock.instant(), "RECONCILIATION",
                    existing.id().toString(), Optional.empty()));
            return new ImportResult(new SettlementFileId(existing.id()), ImportDisposition.CONFLICT,
                    existing.recordCount());
        }

        command.records().stream()
                .sorted(Comparator.comparingInt(SettlementRecordInput::recordNumber))
                .forEach(record -> insertRecord(fileId, record));
        audit.append(new AuditFact(fileAuditId(fileId), actor, "SETTLEMENT_FILE_IMPORTED",
                "SOURCE_EVIDENCE_ACCEPTED", clock.instant(), "RECONCILIATION",
                fileId.toString(), Optional.empty()));
        return new ImportResult(new SettlementFileId(fileId), ImportDisposition.ACCEPTED,
                command.records().size());
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public FileEvidence getFile(SettlementFileId fileId, String providerCode) {
        var file = jdbc.queryForObject("""
                SELECT provider_code, source_system, source_identity, content_fingerprint, raw_content_hash
                FROM settlement_files WHERE file_id = ? AND provider_code = ?
                """, (rs, rowNum) -> new FileMetadata(rs.getString("provider_code"),
                rs.getString("source_system"), rs.getString("source_identity"),
                rs.getString("content_fingerprint").trim(), rs.getString("raw_content_hash").trim()),
                fileId.value(), providerCode);
        var records = jdbc.query("""
                SELECT settlement_record_id, record_number, payment_reference, provider_correlation,
                       provider_transaction_reference, amount, currency
                FROM settlement_records WHERE file_id = ? ORDER BY record_number
                """, (rs, rowNum) -> new StoredSettlementRecord(
                rs.getObject("settlement_record_id", UUID.class), rs.getInt("record_number"),
                Optional.ofNullable(rs.getString("payment_reference")).map(PaymentReference::new),
                Optional.ofNullable(rs.getString("provider_correlation")).map(ProviderCorrelation::new),
                Optional.ofNullable(rs.getString("provider_transaction_reference")),
                rs.getBigDecimal("amount"), java.util.Currency.getInstance(rs.getString("currency").trim()), fileId),
                fileId.value());
        return new FileEvidence(fileId, file.providerCode(), file.sourceSystem(), file.sourceIdentity(),
                file.contentFingerprint(), file.rawContentHash(), records);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markReconciled(List<SettlementFileId> fileIds) {
        fileIds.forEach(fileId -> jdbc.update("""
                UPDATE settlement_files SET processing_status = 'RECONCILED'
                WHERE file_id = ? AND processing_status = 'IMPORTED'
                """, fileId.value()));
    }

    private void insertRecord(UUID fileId, SettlementRecordInput record) {
        var fingerprint = recordFingerprint(record);
        jdbc.update("""
                INSERT INTO settlement_records
                    (settlement_record_id, file_id, record_number, payment_reference,
                     provider_correlation, provider_transaction_reference, amount, currency, record_fingerprint)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), fileId, record.recordNumber(),
                record.paymentReference().map(PaymentReference::value).orElse(null),
                record.providerCorrelation().map(ProviderCorrelation::value).orElse(null),
                record.providerTransactionReference().orElse(null), record.amount(),
                record.currencyCode(), fingerprint);
    }

    private static String hash(byte[] content) {
        return HexFormat.of().formatHex(ContentFingerprint.sha256().digest(content));
    }

    private static String fingerprint(ImportCommand command, byte[] content) {
        var digest = ContentFingerprint.sha256();
        ContentFingerprint.update(digest, command.providerCode());
        ContentFingerprint.update(digest, command.sourceSystem());
        ContentFingerprint.update(digest, command.sourceIdentity());
        ContentFingerprint.update(digest, content);
        command.records().stream().sorted(Comparator.comparingInt(SettlementRecordInput::recordNumber))
                .forEach(record -> ContentFingerprint.update(digest, recordFingerprint(record)));
        return ContentFingerprint.finish(digest);
    }

    private static String recordFingerprint(SettlementRecordInput record) {
        var digest = ContentFingerprint.sha256();
        ContentFingerprint.update(digest, Integer.toString(record.recordNumber()));
        ContentFingerprint.updateOptional(digest, record.paymentReference()
                .map(PaymentReference::value).orElse(null));
        ContentFingerprint.updateOptional(digest, record.providerCorrelation()
                .map(ProviderCorrelation::value).orElse(null));
        ContentFingerprint.updateOptional(digest, record.providerTransactionReference().orElse(null));
        ContentFingerprint.update(digest, record.amount().toPlainString());
        ContentFingerprint.update(digest, record.currencyCode());
        return ContentFingerprint.finish(digest);
    }

    private static UUID fileAuditId(UUID fileId) {
        return UUID.nameUUIDFromBytes(("settlement-file-import:" + fileId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private record ExistingFile(UUID id, String fingerprint, int recordCount) {
    }

    private record FileMetadata(String providerCode, String sourceSystem, String sourceIdentity,
            String contentFingerprint, String rawContentHash) {
    }
}
