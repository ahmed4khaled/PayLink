package com.paylink.paylink.payments.domain;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Short database transactions for dispatch claim and immutable provider request preparation. */
@Service
public class PaymentDispatchTransactions {
    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final PaymentStatusHistoryRepository history;
    private final AuditPort audit;
    private final Clock clock;

    PaymentDispatchTransactions(PaymentRepository payments, PaymentQuoteRepository quotes,
            PaymentStatusHistoryRepository history, AuditPort audit, Clock clock) {
        this.payments = payments;
        this.quotes = quotes;
        this.history = history;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Submission> claim(PaymentReference reference, ActorContext actor) {
        var payment = payments.findByPublicReferenceForUpdate(reference.value()).orElseThrow();
        if (payment.status() != PaymentStatus.FUNDS_HELD) {
            return Optional.empty();
        }
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId())
                .orElseThrow(() -> new IllegalStateException("Payment has no accepted quote"));
        var correlation = payment.publicReference();
        var now = clock.instant();
        payment.recordDispatch(correlation, now);
        payment.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
        var entries = history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id());
        int sequence = entries.size() + 1;
        history.insert(new PaymentStatusHistoryEntity(payment.id(), sequence, PaymentStatus.FUNDS_HELD,
                PaymentStatus.SENT_TO_BILLER, "DISPATCH_CLAIMED", null, now));
        var factId = UUID.nameUUIDFromBytes(("payment-dispatch:" + payment.id())
                .getBytes(StandardCharsets.UTF_8));
        audit.append(new AuditFact(factId, actor, "PAYMENT_DISPATCH_CLAIMED", "DISPATCH_CLAIMED", now,
                "PAYMENT", payment.id().toString(), Optional.empty()));
        return Optional.of(new Submission(new PaymentId(payment.id()),
                new PaymentReference(payment.publicReference()), quote.billerCode(),
                new BillerRequest(new ProviderCorrelation(correlation), quote.providerServiceCode(),
                        quote.subscriberFields(), quote.principal(), new ProviderEvidence(quote.inquiryEvidenceRef())),
                PaymentAdmissionService.view(payment, quote)));
    }

    @Transactional(readOnly = true)
    public com.paylink.paylink.payments.api.PaymentUseCases.PaymentView current(PaymentReference reference) {
        var payment = payments.findByPublicReference(reference.value()).orElseThrow();
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId())
                .orElseThrow(() -> new IllegalStateException("Payment has no accepted quote"));
        return PaymentAdmissionService.view(payment, quote);
    }

    public record Submission(PaymentId paymentId, PaymentReference reference, String billerCode,
            BillerRequest request, PaymentView current) {
    }
}
