package com.paylink.paylink.integration.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.shared.ContractValues;

/** Provider-neutral callback evidence boundary; it never applies a Payment state transition. */
public interface BillerCallbackPort {
    /**
     * Records structurally valid evidence only. Authentication is an ingress responsibility.
     * Joins an existing transaction. A duplicate receipt does not prove financial processing.
     */
    CallbackDisposition record(CallbackPayload payload);

    enum CallbackKind { CONFIRMED, DEFINITIVELY_FAILED, PENDING, UNCERTAIN }

    enum CallbackDisposition { ACCEPTED, DUPLICATE, CONFLICT }

    record CallbackPayload(String providerCode, ProviderCorrelation correlation,
            Optional<String> paymentReference, Optional<String> eventId,
            Optional<String> providerTransactionReference, CallbackKind kind,
            String reasonCode, Optional<Instant> occurredAt,
            Optional<ProviderEvidence> evidence) {
        public CallbackPayload {
            ContractValues.token(providerCode, 64);
            Objects.requireNonNull(correlation);
            Objects.requireNonNull(paymentReference).ifPresent(ref -> ContractValues.token(ref, 64));
            Objects.requireNonNull(eventId).ifPresent(ref -> ContractValues.token(ref, 128));
            Objects.requireNonNull(providerTransactionReference)
                    .ifPresent(ref -> ContractValues.token(ref, 128));
            Objects.requireNonNull(kind);
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(occurredAt);
            Objects.requireNonNull(evidence);
            if ((kind == CallbackKind.CONFIRMED || kind == CallbackKind.DEFINITIVELY_FAILED)
                    && evidence.isEmpty()) {
                throw new IllegalArgumentException("Definitive callback requires evidence");
            }
        }
    }
}
