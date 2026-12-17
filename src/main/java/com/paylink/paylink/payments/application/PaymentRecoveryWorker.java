package com.paylink.paylink.payments.application;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeDisposition;
import com.paylink.paylink.payments.domain.PaymentOutcomeProcessor;
import com.paylink.paylink.payments.domain.PaymentRecoveryTransactions;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.auth.api.ActorContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Polls the persisted bounded schedules for unresolved submissions. Status reads never resubmit a biller payment. */
@Component
@ConditionalOnProperty(prefix = "paylink.payment.recovery", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class PaymentRecoveryWorker {
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentRecoveryWorker.class);
    private final PaymentRecoveryTransactions recovery;
    private final PaymentOutcomeProcessor outcomes;
    private final PaymentDispatcher dispatcher;
    private final BillerAdapterRouter adapters;
    private final Clock clock;

    public PaymentRecoveryWorker(PaymentRecoveryTransactions recovery, PaymentOutcomeProcessor outcomes,
            PaymentDispatcher dispatcher,
            BillerAdapterRouter adapters, Clock clock) {
        this.recovery = recovery;
        this.outcomes = outcomes;
        this.dispatcher = dispatcher;
        this.adapters = adapters;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${paylink.payment.recovery.poll-interval-millis:2000}")
    public void recoverDue() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment recovery cannot run in a database transaction");
        }
        recoverStaleDispatches();
        for (var reference : recovery.unclaimedReferences()) {
            dispatchUnclaimed(reference);
        }
        for (var id : recovery.dueIds()) {
            try {
                recovery.claim(id).ifPresent(this::process);
            } catch (RuntimeException failure) {
                logFailure(id.paymentId().toString(), "STATUS_INQUIRY", failure);
            }
        }
    }

    public void recoverStaleDispatches() {
        for (var id : recovery.staleDispatchIds()) {
            try {
                recovery.moveStaleDispatchToUnknown(id);
            } catch (RuntimeException failure) {
                logFailure(id.toString(), "STALE_DISPATCH", failure);
            }
        }
    }

    private void dispatchUnclaimed(com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference reference) {
        var correlation = new CorrelationId(UUID.nameUUIDFromBytes(
                ("payment-recovery-dispatch:" + reference.value())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try {
            dispatcher.dispatch(reference, new ActorContext.SystemActor("PAYMENT", correlation));
        } catch (RuntimeException failure) {
            logFailure(reference.value(), "DISPATCH", failure);
        }
    }

    private static void logFailure(String paymentReference, String stage, RuntimeException failure) {
        LOGGER.warn("Payment recovery item failed payment={} stage={} failureType={}", paymentReference, stage,
                failure.getClass().getSimpleName());
    }

    private void process(PaymentRecoveryTransactions.InquiryClaim claim) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Provider status inquiry cannot run in a database transaction");
        }
        var adapter = adapters.find(claim.billerCode()).orElse(null);
        BillerResult result;
        if (adapter == null) {
            result = uncertain(claim, "provider-unavailable");
        } else {
            try {
                result = adapter.inquireStatus(claim.correlation());
                if (result == null || !result.correlation().equals(claim.correlation())) {
                    result = uncertain(claim, "invalid-provider-response");
                }
            } catch (RuntimeException unavailable) {
                result = uncertain(claim, "status-unavailable");
            }
        }
        var correlationId = new CorrelationId(UUID.nameUUIDFromBytes(
                ("status-inquiry:" + claim.paymentId().value() + ":" + claim.id().attemptNo())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var actor = new ActorContext.SystemActor("PAYMENT", correlationId);
        var evidence = new OutcomeEvidence(claim.reference(), claim.billerCode(), EvidenceSource.BILLER_STATUS_QUERY,
                kind(result.kind()), result.reasonCode(), result.evidence().map(e -> e.reference()),
                clock.instant(), correlationId, result.receiptReference());
        var disposition = outcomes.apply(evidence, Optional.of(claim.id())).disposition();
        logOutcomeDisposition(LOGGER, claim.paymentId().value().toString(), claim.id().attemptNo(), disposition);
    }

    static void logOutcomeDisposition(Logger logger, String paymentId, int attemptNo,
            OutcomeDisposition disposition) {
        switch (disposition) {
            case APPLIED -> logger.info("Payment status inquiry applied payment={} attempt={}", paymentId, attemptNo);
            case DUPLICATE -> logger.info("Payment status inquiry duplicate payment={} attempt={}",
                    paymentId, attemptNo);
            case NO_CHANGE -> logger.debug("Payment status inquiry made no change payment={} attempt={}",
                    paymentId, attemptNo);
            case CONFLICT -> logger.warn("Payment status inquiry evidence rejected payment={} attempt={}",
                    paymentId, attemptNo);
        }
    }

    private static EvidenceKind kind(ResultKind kind) {
        return switch (kind) {
            case CONFIRMED -> EvidenceKind.CONFIRMED;
            case DEFINITIVELY_FAILED -> EvidenceKind.DEFINITIVELY_FAILED;
            case PENDING -> EvidenceKind.PENDING;
            case UNCERTAIN -> EvidenceKind.UNCERTAIN;
        };
    }

    private static BillerResult uncertain(PaymentRecoveryTransactions.InquiryClaim claim, String reason) {
        return new BillerResult(claim.correlation(), ResultKind.UNCERTAIN, Optional.empty(), reason, Optional.empty());
    }
}
