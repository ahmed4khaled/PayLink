package com.paylink.paylink.shared;

import java.time.Instant;
import java.util.UUID;

/** Narrow audit request boundary that avoids an Authentication-to-Audit module dependency. */
public interface AuthenticationAudit {
    void record(UUID accountId, AccountIdentity.AccountRole role, UUID correlationId,
            String action, Instant occurredAt, UUID sessionId);

    void recordFailure(UUID accountId, UUID correlationId, String action, String reason,
            Instant occurredAt, UUID eventId);
}
