package com.paylink.paylink.audit.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.ContractValues;

public interface AuditPort {
    /**
     * Joins the caller's transaction. A matching fact replay returns the original audit ID.
     * Conflicting fact identity fails the append. Failure of a required append rolls back the write.
     */
    AuditId append(AuditFact fact);

    record AuditId(UUID value) {
        public AuditId {
            ContractValues.id(value);
        }
    }

    /** Safe audit scalars. The trusted actor supplies who acted and the correlation reference. */
    record AuditFact(UUID factId, ActorContext actor, String action, String reasonCode,
            Instant occurredAt, String source, String objectReference, Optional<UUID> movementId) {
        public AuditFact {
            ContractValues.id(factId);
            Objects.requireNonNull(actor);
            ContractValues.token(action, 64);
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(occurredAt);
            ContractValues.token(source, 64);
            ContractValues.token(objectReference, 128);
            Objects.requireNonNull(movementId).ifPresent(ContractValues::id);
        }
    }
}
