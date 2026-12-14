package com.paylink.paylink.audit.application;

import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AuthenticationAudit;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.springframework.stereotype.Component;

/** Adapts the narrow Authentication audit request to the common immutable audit log. */
@Component
public class AuthenticationAuditAdapter implements AuthenticationAudit {
    private static final String COMPONENT = "authentication";
    private final AuditPort audit;

    public AuthenticationAuditAdapter(AuditPort audit) { this.audit = audit; }

    @Override
    public void record(UUID accountId, com.paylink.paylink.shared.AccountIdentity.AccountRole role,
            UUID correlationId, String action, java.time.Instant occurredAt, UUID sessionId) {
        audit.append(new AuditPort.AuditFact(UUID.randomUUID(),
                new ActorContext.Authenticated(new AccountId(accountId), role,
                        new CorrelationId(correlationId)), action, "SUCCESS", occurredAt, COMPONENT,
                sessionId.toString(), Optional.empty()));
    }
}
