package com.paylink.paylink.reconciliation.application;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.reconciliation.api.ReconciliationPort;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.ReconciliationCommand;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal, explicit report requests. A file import alone cannot define an authoritative window. */
@Service
@ConditionalOnProperty(name = "paylink.broker.enabled", havingValue = "true")
public class ReportRequests {
    private final JdbcTemplate jdbc;
    private final ReconciliationPort reports;

    public ReportRequests(JdbcTemplate jdbc, ReconciliationPort reports) {
        this.jdbc = jdbc;
        this.reports = reports;
    }

    @Transactional
    public UUID enqueue(ReconciliationCommand request) {
        var event = UUID.randomUUID();
        jdbc.update("INSERT INTO work_outbox(event_id,topic) VALUES (?, 'reconciliation')", event);
        jdbc.update("""
                INSERT INTO reconciliation_requests
                    (event_id,provider_code,run_key,from_inclusive,to_exclusive,file_ids,included_states)
                VALUES (?,?,?,?,?,?,?)
                """, event, request.providerCode(), request.runKey(), request.fromInclusive().atOffset(ZoneOffset.UTC),
                request.toExclusive().atOffset(ZoneOffset.UTC),
                request.fileIds().stream().map(id -> id.value().toString()).collect(Collectors.joining(",")),
                request.includedPaymentStates().stream().map(Enum::name).sorted().collect(Collectors.joining(",")));
        return event;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void process(UUID event) {
        var command = jdbc.queryForObject("SELECT * FROM reconciliation_requests WHERE event_id=?",
                (row, index) -> new ReconciliationCommand(row.getString("provider_code"), row.getString("run_key"),
                        row.getObject("from_inclusive", OffsetDateTime.class).toInstant(),
                        row.getObject("to_exclusive", OffsetDateTime.class).toInstant(),
                        Arrays.stream(row.getString("file_ids").split(",")).filter(id -> !id.isEmpty())
                                .map(id -> new SettlementFileId(UUID.fromString(id))).toList(),
                        Arrays.stream(row.getString("included_states").split(",")).map(PaymentState::valueOf)
                                .collect(Collectors.toSet())), event);
        var report = reports.reconcile(command, new SystemActor("RECONCILIATION", new CorrelationId(event)));
        jdbc.update("UPDATE reconciliation_requests SET run_id=?, disposition=? WHERE event_id=?",
                report.runId().value(), report.disposition().name(), event);
    }
}
