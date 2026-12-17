package com.paylink.paylink.integration.api;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** Provider boundary. Calls that perform HTTP must run outside financial database locks. */
public interface BillerAdapter {
    String code();

    InquiryResult inquire(BillInquiry inquiry);

    /**
     * Submits once using a stable provider correlation reference. A dispatch claim is not send
     * evidence. A timeout or ambiguous response does not establish definitive failure or permit blind redispatch.
     * A PENDING submission establishes acceptance only with adapter-validated evidence bound to the request.
     */
    BillerResult submit(BillerRequest request);

    /** Queries the existing provider correlation reference without submitting another payment. */
    BillerResult inquireStatus(ProviderCorrelation correlation);

    /** Maximum execution timeout for this adapter's payment submission call. */
    Duration paymentSubmissionTimeout();

    /** Maximum execution timeout for this adapter's status query call. */
    Duration statusQueryTimeout();

    record ProviderCorrelation(String value) {
        public ProviderCorrelation {
            ContractValues.token(value, 64);
        }
    }

    /** Safe reference to material whose authority and correlation the adapter must verify. */
    record ProviderEvidence(String reference) {
        public ProviderEvidence {
            ContractValues.token(reference, 128);
        }
    }

    record BillInquiry(String providerServiceCode, Map<String, String> subscriberFields,
            CorrelationId traceId) {
        public BillInquiry {
            ContractValues.token(providerServiceCode, 64);
            subscriberFields = ContractValues.subscriberFields(subscriberFields);
            Objects.requireNonNull(traceId);
        }
    }

    record BillerRequest(ProviderCorrelation correlation, String providerServiceCode,
            Map<String, String> subscriberFields, Money principal, ProviderEvidence quotedEvidence) {
        public BillerRequest {
            Objects.requireNonNull(correlation);
            ContractValues.token(providerServiceCode, 64);
            subscriberFields = ContractValues.subscriberFields(subscriberFields);
            ContractValues.positiveEgp(principal);
            Objects.requireNonNull(quotedEvidence);
        }
    }

    enum InquiryKind { QUOTED, REFUSED, UNAVAILABLE }

    record InquiryResult(InquiryKind kind, Optional<Money> principal,
            Optional<ProviderEvidence> evidence, String reasonCode) {
        public InquiryResult {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(principal);
            Objects.requireNonNull(evidence);
            ContractValues.token(reasonCode, 64);
            if ((kind == InquiryKind.QUOTED) != principal.isPresent()
                    || (kind != InquiryKind.UNAVAILABLE && evidence.isEmpty())) {
                throw new IllegalArgumentException("Inquiry evidence does not match outcome");
            }
            principal.ifPresent(ContractValues::positiveEgp);
        }
    }

    enum ResultKind { CONFIRMED, DEFINITIVELY_FAILED, PENDING, UNCERTAIN }

    /**
     * Definitive outcomes require authoritative evidence. Receipt reference is optional,
     * separately classified as customer-safe by the adapter, and valid only for confirmed success.
     * These structural checks do not verify the provider's evidence.
     */
    record BillerResult(ProviderCorrelation correlation, ResultKind kind,
            Optional<ProviderEvidence> evidence, String reasonCode, Optional<String> receiptReference) {
        public BillerResult {
            Objects.requireNonNull(correlation);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(evidence);
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(receiptReference).ifPresent(ref -> ContractValues.token(ref, 128));
            if ((kind == ResultKind.CONFIRMED || kind == ResultKind.DEFINITIVELY_FAILED)
                    && evidence.isEmpty()) {
                throw new IllegalArgumentException("Definitive result requires evidence");
            }
            if (kind != ResultKind.CONFIRMED && receiptReference.isPresent()) {
                throw new IllegalArgumentException("Receipt requires confirmed success");
            }
        }
    }
}
