package com.paylink.paylink.audit.application;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService implements AuditPort {
    private static final String INSERT = """
            INSERT INTO audit_log_entries (fact_id, actor_type, actor_account_id, actor_component,
                action, reason_code, source_module, object_reference, occurred_at, correlation_id, movement_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (fact_id) DO NOTHING
            """;

    private static final String FIND = """
            SELECT actor_type, actor_account_id, actor_component, action, reason_code, source_module,
                object_reference, occurred_at, correlation_id, movement_id
            FROM audit_log_entries WHERE fact_id = ?
            """;

    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditId append(AuditFact fact) {
        var submitted = StoredFact.from(fact);
        int inserted = jdbc.update(INSERT, fact.factId(), submitted.actorType(), submitted.actorAccountId(),
                submitted.actorComponent(), submitted.action(), submitted.reasonCode(), submitted.source(),
                submitted.objectReference(), submitted.occurredAt().atOffset(ZoneOffset.UTC),
                submitted.correlationId(), submitted.movementId());
        if (inserted == 0) {
            // At READ COMMITTED a separate statement can see the committed winner of the insert race.
            var existing = jdbc.queryForObject(FIND, (rs, rowNum) -> new StoredFact(
                    rs.getString("actor_type"), rs.getObject("actor_account_id", UUID.class),
                    rs.getString("actor_component"), rs.getString("action"), rs.getString("reason_code"),
                    rs.getString("source_module"), rs.getString("object_reference"),
                    rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                    rs.getObject("correlation_id", UUID.class), rs.getObject("movement_id", UUID.class)),
                    fact.factId());
            if (!submitted.equals(existing)) {
                throw new FactConflictException(fact.factId());
            }
        }
        return new AuditId(fact.factId());
    }

    private record StoredFact(String actorType, UUID actorAccountId, String actorComponent, String action,
            String reasonCode, String source, String objectReference, Instant occurredAt, UUID correlationId,
            UUID movementId) {

        static StoredFact from(AuditFact fact) {
            // Normalize before binding so the same microsecond is used for writes and replay comparisons.
            var occurredAt = fact.occurredAt().truncatedTo(ChronoUnit.MICROS);
            var correlationId = fact.actor().correlationId().value();
            var movementId = fact.movementId().orElse(null);
            return switch (fact.actor()) {
                // V3 records the account identity. The actor role is authorization context.
                case Authenticated actor -> new StoredFact("AUTHENTICATED", actor.accountId().value(), null,
                        fact.action(), fact.reasonCode(), fact.source(), fact.objectReference(), occurredAt,
                        correlationId, movementId);
                case SystemActor actor -> new StoredFact("SYSTEM", null, actor.component(),
                        fact.action(), fact.reasonCode(), fact.source(), fact.objectReference(), occurredAt,
                        correlationId, movementId);
            };
        }
    }

    static final class FactConflictException extends IllegalStateException {
        FactConflictException(UUID factId) {
            super("Audit fact ID already exists with different material: " + factId);
        }
    }
}
