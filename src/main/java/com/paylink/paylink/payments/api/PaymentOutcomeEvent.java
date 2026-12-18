package com.paylink.paylink.payments.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** Payment-owned event contract for an authoritative, final customer-visible outcome. */
public record PaymentOutcomeEvent(UUID eventId, PaymentId paymentId, PaymentReference reference,
        AccountId recipientAccountId, Outcome outcome, Money confirmedTotal,
        Optional<String> safeResultCode, Instant occurredAt, CorrelationId correlationId) {
    public PaymentOutcomeEvent {
        ContractValues.id(eventId);
        Objects.requireNonNull(paymentId);
        Objects.requireNonNull(reference);
        Objects.requireNonNull(recipientAccountId);
        Objects.requireNonNull(outcome);
        ContractValues.positiveEgp(confirmedTotal);
        Objects.requireNonNull(safeResultCode).ifPresent(code -> ContractValues.token(code, 64));
        Objects.requireNonNull(occurredAt);
        Objects.requireNonNull(correlationId);
    }

    public enum Outcome { SUCCESS, FAILURE }
}
