package com.paylink.paylink.accounts.api;

import java.time.Instant;
import java.util.Objects;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.PaymentId;

/** Internal Accounts module boundary for Payment's transaction-scoped velocity-block request. */
public interface AccountVelocityBlockPort {
    /**
     * Persists a fixed block and its audit fact in the caller's admission transaction. A false result
     * means an active block already exists and its expiry was left unchanged. This is not a REST command.
     */
    boolean createVelocityBlock(VelocityBlockCommand command);

    record VelocityBlockCommand(AccountId accountId, PaymentId triggeringPaymentId,
            Instant attemptedAt, Instant expiresAt, ActorContext actor) {
        public VelocityBlockCommand {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(triggeringPaymentId);
            Objects.requireNonNull(attemptedAt);
            Objects.requireNonNull(expiresAt);
            Objects.requireNonNull(actor);
            if (!expiresAt.isAfter(attemptedAt)) {
                throw new IllegalArgumentException("Velocity block expiry must follow its triggering attempt");
            }
        }
    }
}
