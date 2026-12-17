package com.paylink.paylink.payments.application;

import java.time.Clock;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.domain.PaymentDispatchTransactions;
import com.paylink.paylink.payments.domain.PaymentOutcomeProcessor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Claims dispatch in a committed transaction, performs provider I/O, then applies the observation. */
@Service
public class PaymentDispatcher {
    private final PaymentDispatchTransactions dispatches;
    private final PaymentOutcomeProcessor outcomes;
    private final BillerAdapterRouter adapters;
    private final Clock clock;

    public PaymentDispatcher(PaymentDispatchTransactions dispatches, PaymentOutcomeProcessor outcomes,
            BillerAdapterRouter adapters, Clock clock) {
        this.dispatches = dispatches;
        this.outcomes = outcomes;
        this.adapters = adapters;
        this.clock = clock;
    }

    public PaymentUseCases.PaymentView dispatch(PaymentUseCases.PaymentReference reference,
            com.paylink.paylink.auth.api.ActorContext actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Provider submission cannot run in a database transaction");
        }
        var submission = dispatches.claim(reference, actor);
        if (submission.isEmpty()) {
            return dispatches.current(reference);
        }
        var claimed = submission.orElseThrow();
        var adapter = adapters.find(claimed.billerCode()).orElse(null);
        BillerResult result;
        if (adapter == null) {
            result = uncertain(claimed.request().correlation(), "provider-unavailable");
        } else {
            try {
                result = adapter.submit(claimed.request());
                if (result == null || !result.correlation().equals(claimed.request().correlation())
                        || (result.kind() == ResultKind.PENDING && result.evidence().isEmpty())) {
                    result = uncertain(claimed.request().correlation(), "invalid-provider-response");
                }
            } catch (RuntimeException providerFailure) {
                result = uncertain(claimed.request().correlation(), "ambiguous-provider-response");
            }
        }
        var evidence = new OutcomeEvidence(claimed.reference(), claimed.billerCode(), EvidenceSource.BILLER_SUBMISSION,
                evidenceKind(result.kind()), result.reasonCode(), result.evidence().map(e -> e.reference()),
                clock.instant(), actor.correlationId(), result.receiptReference());
        return outcomes.apply(evidence).current();
    }

    private static EvidenceKind evidenceKind(ResultKind resultKind) {
        return switch (resultKind) {
            case CONFIRMED -> EvidenceKind.CONFIRMED;
            case DEFINITIVELY_FAILED -> EvidenceKind.DEFINITIVELY_FAILED;
            case PENDING -> EvidenceKind.PENDING;
            case UNCERTAIN -> EvidenceKind.UNCERTAIN;
        };
    }

    private static BillerResult uncertain(ProviderCorrelation correlation, String reason) {
        return new BillerResult(correlation, ResultKind.UNCERTAIN, Optional.empty(), reason, Optional.empty());
    }
}
