package com.paylink.paylink.auth.api;

import java.util.Objects;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractValues;

/** Server-derived actor facts. Constructing this DTO does not authenticate or authorize a caller. */
public sealed interface ActorContext permits ActorContext.Authenticated, ActorContext.SystemActor {
    CorrelationId correlationId();

    record Authenticated(AccountId accountId, AccountRole role, CorrelationId correlationId)
            implements ActorContext {
        public Authenticated {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(role);
            Objects.requireNonNull(correlationId);
        }
    }

    record SystemActor(String component, CorrelationId correlationId) implements ActorContext {
        public SystemActor {
            ContractValues.token(component, 64);
            Objects.requireNonNull(correlationId);
        }
    }
}
