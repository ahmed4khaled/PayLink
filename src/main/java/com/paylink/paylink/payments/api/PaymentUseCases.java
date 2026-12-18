package com.paylink.paylink.payments.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

public interface PaymentUseCases {
    QuoteView inquire(InquiryCommand command, ActorContext actor);

    /**
     * Scopes the client key to the authenticated payer. A matching replay returns the original
     * reference and recorded result or current state, including a saved safe receipt when present.
     * Resolve replay before new admission, posting or dispatch effects. Changed intent conflicts.
     */
    PayResult pay(PayCommand command, ActorContext actor);

    enum PayDisposition { CREATED, REPLAYED }

    /** Identifies whether this call admitted a new logical payment or returned an identical replay. */
    record PayResult(PaymentView payment, PayDisposition disposition) {
        public PayResult {
            Objects.requireNonNull(payment);
            Objects.requireNonNull(disposition);
        }
    }

    /** Reads a payment only within the caller's authorized scope. */
    PaymentView get(PaymentReference reference, ActorContext actor);

    /** Applies authoritative evidence through Payment's guarded outcome path. */
    OutcomeResult applyOutcome(OutcomeEvidence evidence);

    record QuoteId(UUID value) {
        public QuoteId {
            ContractValues.id(value);
        }
    }

    record PaymentReference(String value) {
        public PaymentReference {
            ContractValues.token(value, 64);
        }
    }

    record InquiryCommand(ServiceId serviceId, Map<String, String> subscriberFields) {
        public InquiryCommand {
            Objects.requireNonNull(serviceId);
            subscriberFields = ContractValues.subscriberFields(subscriberFields);
        }
    }

    record PayCommand(QuoteId quoteId, String idempotencyKey) {
        public PayCommand {
            Objects.requireNonNull(quoteId);
            ContractValues.token(idempotencyKey, 128);
        }
    }

    sealed interface QuoteView permits OfferedQuote, InquiryProblem {
    }

    record OfferedQuote(QuoteId quoteId, ServiceId serviceId, Money principal,
            Money fee, Money total, Instant expiresAt) implements QuoteView {
        public OfferedQuote {
            Objects.requireNonNull(quoteId);
            Objects.requireNonNull(serviceId);
            ContractValues.total(principal, fee, total);
            Objects.requireNonNull(expiresAt);
        }
    }

    enum InquiryFailure { REFUSED, UNAVAILABLE }

    record InquiryProblem(InquiryFailure failure, String reasonCode) implements QuoteView {
        public InquiryProblem {
            Objects.requireNonNull(failure);
            ContractValues.token(reasonCode, 64);
        }
    }

    enum PaymentState {
        INITIATED, FUNDS_HELD, SENT_TO_BILLER, COMPLETED, FAILED, UNKNOWN, REJECTED, REFUNDED
    }

    /** Customer-visible result. A safe receipt reference is separate from internal evidence. */
    record PaymentView(PaymentReference reference, PaymentState state, Money principal,
            Money fee, Money total, Optional<String> resultCode, Optional<String> receiptReference) {
        public PaymentView {
            Objects.requireNonNull(reference);
            Objects.requireNonNull(state);
            ContractValues.total(principal, fee, total);
            Objects.requireNonNull(resultCode).ifPresent(code -> ContractValues.token(code, 64));
            Objects.requireNonNull(receiptReference).ifPresent(ref -> ContractValues.token(ref, 128));
            if (state != PaymentState.COMPLETED && receiptReference.isPresent()) {
                throw new IllegalArgumentException("Receipt requires a completed payment");
            }
        }
    }

    enum EvidenceSource { BILLER_SUBMISSION, BILLER_STATUS_QUERY, AUTHENTICATED_CALLBACK }

    enum EvidenceKind { CONFIRMED, DEFINITIVELY_FAILED, PENDING, UNCERTAIN }

    /** Carries evidence from trusted composition. A dispatch claim alone is not outcome evidence. */
    record OutcomeEvidence(PaymentReference reference, String billerCode, EvidenceSource source,
            EvidenceKind kind, String reasonCode, Optional<String> evidenceRef,
            Instant observedAt, CorrelationId correlationId, Optional<String> receiptReference) {
        public OutcomeEvidence {
            Objects.requireNonNull(reference);
            ContractValues.token(billerCode, 64);
            Objects.requireNonNull(source);
            Objects.requireNonNull(kind);
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(evidenceRef).ifPresent(ref -> ContractValues.token(ref, 128));
            Objects.requireNonNull(observedAt);
            Objects.requireNonNull(correlationId);
            Objects.requireNonNull(receiptReference).ifPresent(ref -> ContractValues.token(ref, 128));
            if ((kind == EvidenceKind.CONFIRMED || kind == EvidenceKind.DEFINITIVELY_FAILED)
                    && evidenceRef.isEmpty()) {
                throw new IllegalArgumentException("Definitive outcome requires evidence");
            }
            if (kind != EvidenceKind.CONFIRMED && receiptReference.isPresent()) {
                throw new IllegalArgumentException("Receipt requires confirmed success");
            }
        }
    }

    enum OutcomeDisposition { APPLIED, DUPLICATE, NO_CHANGE, CONFLICT }

    record OutcomeResult(OutcomeDisposition disposition, PaymentView current) {
        public OutcomeResult {
            Objects.requireNonNull(disposition);
            Objects.requireNonNull(current);
        }
    }

    enum Error {
        FORBIDDEN, ACCOUNT_BLOCKED, NOT_FOUND, QUOTE_EXPIRED, RECONFIRMATION_REQUIRED,
        PAYER_WALLET_MISSING, IDEMPOTENCY_CONFLICT
    }

    final class PaymentFailure extends RuntimeException {
        private final Error error;

        public PaymentFailure(Error error) {
            super(Objects.requireNonNull(error).name());
            this.error = error;
        }

        public Error error() {
            return error;
        }
    }
}
