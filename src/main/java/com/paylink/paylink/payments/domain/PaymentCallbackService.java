package com.paylink.paylink.payments.domain;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.integration.api.AuthenticatedCallbackPort;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerCallbackPort;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackKind;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** The payment lock precedes the receipt key, outcome history, hold and ledger locks. */
@Service
@Profile("provider-mocks & !prod & !production")
public class PaymentCallbackService implements AuthenticatedCallbackPort {
    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final BillerCallbackPort receipts;
    private final PaymentOutcomeProcessor outcomes;
    private final AuditPort audit;
    private final Clock clock;

    PaymentCallbackService(PaymentRepository payments, PaymentQuoteRepository quotes, BillerCallbackPort receipts,
            PaymentOutcomeProcessor outcomes, AuditPort audit, Clock clock) {
        this.payments = payments;
        this.quotes = quotes;
        this.receipts = receipts;
        this.outcomes = outcomes;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CallbackDisposition deliver(CallbackPayload payload, Predicate<BillerRequest> matchesOriginal) {
        var reference = payload.correlation().value();
        var actor = new SystemActor("PAYMENT", new CorrelationId(UUID.randomUUID()));
        var payment = payments.findByPublicReferenceForUpdate(reference).orElse(null);
        if (payment == null) {
            // Signed mock probes without a local payment remain quarantined as evidence only.
            var disposition = receipts.record(payload);
            return record(actor, payload, "CALLBACK_UNMATCHED", disposition);
        }
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId()).orElseThrow();
        if (!reference.equals(payment.providerCorrelation()) || payment.dispatchClaimedAt() == null
                || !quote.billerCode().equals(payload.providerCode())
                || payload.paymentReference().filter(value -> !value.equals(reference)).isPresent()
                || payload.eventId().isEmpty() || payload.evidence().isEmpty()
                || (payload.kind() != CallbackKind.CONFIRMED && payload.kind() != CallbackKind.DEFINITIVELY_FAILED)
                || !matchesOriginal.test(new BillerRequest(payload.correlation(), quote.providerServiceCode(),
                        quote.subscriberFields(), quote.principal(),
                        new ProviderEvidence(quote.inquiryEvidenceRef())))) {
            return record(actor, payload, "CALLBACK_BINDING_REJECTED", CallbackDisposition.CONFLICT);
        }
        var receipt = receipts.record(payload);
        if (receipt == CallbackDisposition.CONFLICT) {
            return record(actor, payload, "CALLBACK_RECEIPT_CONFLICT", receipt);
        }
        // Even a pre-integration receipt must be checked against the actual payment outcome.
        var kind = payload.kind() == CallbackKind.CONFIRMED ? EvidenceKind.CONFIRMED : EvidenceKind.DEFINITIVELY_FAILED;
        var outcome = outcomes.applyCallback(new OutcomeEvidence(new PaymentReference(reference), quote.billerCode(),
                EvidenceSource.AUTHENTICATED_CALLBACK, kind, payload.reasonCode(),
                payload.evidence().map(ProviderEvidence::reference), clock.instant(), actor.correlationId(),
                Optional.empty()));
        if (outcome.disposition() == OutcomeDisposition.CONFLICT) {
            return record(actor, payload, "CALLBACK_OUTCOME_CONFLICT", CallbackDisposition.CONFLICT);
        }
        return record(actor, payload, "CALLBACK_" + outcome.disposition(), receipt);
    }

    private CallbackDisposition record(SystemActor actor, CallbackPayload payload, String action,
            CallbackDisposition disposition) {
        audit.append(new AuditFact(UUID.randomUUID(), actor, action, disposition.name(), clock.instant(),
                "PAYMENT", payload.correlation().value(), Optional.empty()));
        return disposition;
    }
}
