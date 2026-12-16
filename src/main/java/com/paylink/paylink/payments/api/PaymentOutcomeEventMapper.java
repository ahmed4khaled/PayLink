package com.paylink.paylink.payments.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;

/** Maps only authoritative Payment states to stable event identities. */
public final class PaymentOutcomeEventMapper {
    private PaymentOutcomeEventMapper() {
    }

    public static Optional<PaymentOutcomeEvent> fromCommittedPayment(PaymentView payment,
            PaymentId paymentId, AccountId recipient, Instant occurredAt, CorrelationId correlationId) {
        var outcome = switch (payment.state()) {
            case COMPLETED -> PaymentOutcomeEvent.Outcome.SUCCESS;
            case REFUNDED -> PaymentOutcomeEvent.Outcome.FAILURE;
            case INITIATED, FUNDS_HELD, SENT_TO_BILLER, UNKNOWN, FAILED, REJECTED -> null;
        };
        if (outcome == null) {
            return Optional.empty();
        }
        var identity = paymentId.value() + ":payment-outcome:" + outcome;
        var eventId = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
        return Optional.of(new PaymentOutcomeEvent(eventId, paymentId, payment.reference(), recipient, outcome,
                payment.total(), payment.resultCode(), occurredAt, correlationId));
    }

    public static boolean isFinal(PaymentState state) {
        return state == PaymentState.COMPLETED || state == PaymentState.REFUNDED;
    }
}
