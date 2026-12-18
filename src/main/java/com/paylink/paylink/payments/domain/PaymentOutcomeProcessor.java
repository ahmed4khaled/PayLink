package com.paylink.paylink.payments.domain;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.fees.api.FeePort;
import com.paylink.paylink.fees.api.FeePort.FeeQuote;
import com.paylink.paylink.payments.api.PaymentOutcomeEventMapper;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind;
import com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeResult;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.CommissionPosting;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;
import com.paylink.paylink.wallet.api.WalletPort.ReleaseCommand;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Applies provider and reconciliation evidence with the required wallet and history effects atomically. */
@Service
public class PaymentOutcomeProcessor {
    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final PaymentStatusHistoryRepository history;
    private final StatusInquiryAttemptRepository inquiries;
    private final WalletPort wallet;
    private final AccountPort accounts;
    private final FeePort fees;
    private final AuditPort audit;
    private final ApplicationEventPublisher events;
    private final Duration acceptanceWait;
    private final PaymentStateMachine states = new PaymentStateMachine();

    PaymentOutcomeProcessor(PaymentRepository payments, PaymentQuoteRepository quotes,
            PaymentStatusHistoryRepository history, StatusInquiryAttemptRepository inquiries,
            WalletPort wallet, AccountPort accounts,
            FeePort fees, AuditPort audit, ApplicationEventPublisher events,
            @Value("${paylink.payment.async-acceptance-wait:PT1M}") Duration acceptanceWait) {
        this.payments = payments;
        this.quotes = quotes;
        this.history = history;
        this.inquiries = inquiries;
        this.wallet = wallet;
        this.accounts = accounts;
        this.fees = fees;
        this.audit = audit;
        this.events = events;
        if (acceptanceWait.isZero() || acceptanceWait.isNegative()) {
            throw new IllegalArgumentException("async acceptance wait must be positive");
        }
        this.acceptanceWait = acceptanceWait;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public OutcomeResult apply(OutcomeEvidence evidence) {
        return apply(evidence, Optional.empty());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public OutcomeResult apply(OutcomeEvidence evidence, Optional<StatusInquiryAttemptEntity.Id> recoveryAttempt) {
        return applyLocked(evidence, recoveryAttempt);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutcomeResult applyCallback(OutcomeEvidence evidence) {
        if (evidence.source() != EvidenceSource.AUTHENTICATED_CALLBACK || target(evidence.kind()) == null) {
            throw new IllegalArgumentException("Expected definitive callback evidence");
        }
        return applyLocked(evidence, Optional.empty());
    }

    private OutcomeResult applyLocked(OutcomeEvidence evidence,
            Optional<StatusInquiryAttemptEntity.Id> recoveryAttempt) {
        var payment = payments.findByPublicReferenceForUpdate(evidence.reference().value())
                .orElseThrow(() -> new IllegalArgumentException("Unknown payment reference"));
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId())
                .orElseThrow(() -> new IllegalStateException("Payment has no accepted quote"));
        var recoveryRow = Optional.<StatusInquiryAttemptEntity>empty();
        if (recoveryAttempt.isPresent()) {
            var id = recoveryAttempt.orElseThrow();
            if (evidence.source() != EvidenceSource.BILLER_STATUS_QUERY
                    || !id.paymentId().equals(payment.id())) {
                return result(OutcomeDisposition.CONFLICT, payment, quote);
            }
            recoveryRow = inquiries.findForUpdate(id);
            if (recoveryRow.isEmpty() || recoveryRow.orElseThrow().startedAt() == null) {
                return result(OutcomeDisposition.CONFLICT, payment, quote);
            }
        }
        if (!quote.billerCode().equals(evidence.billerCode())) {
            return result(OutcomeDisposition.CONFLICT, payment, quote);
        }
        var target = target(evidence.kind());
        if (target == null) {
            return result(applyNonFinalOutcome(payment, evidence, recoveryRow), payment, quote);
        }

        if (payment.status() == PaymentStatus.COMPLETED || payment.status() == PaymentStatus.REFUNDED) {
            var last = lastHistory(payment.id());
            var finalTarget = target == PaymentStatus.FAILED ? PaymentStatus.REFUNDED : target;
            var same = payment.status() == finalTarget && last.toStatus() == finalTarget
                    && evidence.evidenceRef().filter(ref -> ref.equals(last.evidenceRef())).isPresent()
                    && evidence.reasonCode().equals(last.reasonCode())
                    && (finalTarget != PaymentStatus.COMPLETED
                            || Objects.equals(evidence.receiptReference().orElse(null),
                                    payment.receiptReference()));
            if (same) {
                finishRecoveryAttempt(recoveryRow, evidence);
            }
            return result(same ? OutcomeDisposition.DUPLICATE : OutcomeDisposition.CONFLICT, payment, quote);
        }
        if (payment.status() != PaymentStatus.SENT_TO_BILLER && payment.status() != PaymentStatus.UNKNOWN) {
            return result(OutcomeDisposition.CONFLICT, payment, quote);
        }

        var paymentId = new PaymentId(payment.id());
        var holdId = wallet.findHoldByPaymentId(paymentId)
                .orElseThrow(() -> new IllegalStateException("Admitted payment has no durable wallet hold"));
        var now = evidence.observedAt();
        applyFinancialOutcome(payment, quote, paymentId, holdId, evidence, target, now);

        var current = PaymentAdmissionService.view(payment, quote);
        var notice = PaymentOutcomeEventMapper.fromCommittedPayment(current, paymentId,
                new AccountId(payment.payerAccountId()), now, evidence.correlationId());
        notice.ifPresent(events::publishEvent);
        finishRecoveryAttempt(recoveryRow, evidence);
        return new OutcomeResult(OutcomeDisposition.APPLIED, current);
    }

    private OutcomeDisposition applyNonFinalOutcome(PaymentEntity payment, OutcomeEvidence evidence,
            Optional<StatusInquiryAttemptEntity> recoveryRow) {
        if (evidence.source() == EvidenceSource.BILLER_STATUS_QUERY) {
            finishRecoveryAttempt(recoveryRow, evidence);
            return OutcomeDisposition.NO_CHANGE;
        }
        if (payment.status() != PaymentStatus.SENT_TO_BILLER || payment.dispatchClaimedAt() == null
                || payment.providerCorrelation() == null) {
            return OutcomeDisposition.NO_CHANGE;
        }

        var accepted = evidence.kind() == EvidenceKind.PENDING && evidence.evidenceRef().isPresent();
        // A SENT_TO_BILLER payment has inquiry rows only after acceptance was recorded.
        if (inquiries.existsById(new StatusInquiryAttemptEntity.Id(payment.id(), 1))) {
            return OutcomeDisposition.NO_CHANGE;
        }
        var observedAt = evidence.observedAt();
        if (accepted) {
            var factId = UUID.nameUUIDFromBytes(("payment-provider-accepted:" + payment.id())
                    .getBytes(StandardCharsets.UTF_8));
            audit.append(new AuditFact(factId, evidenceActor(evidence), "PAYMENT_PROVIDER_ACCEPTED",
                    evidence.reasonCode(), observedAt, "PAYMENT", evidence.evidenceRef().orElseThrow(),
                    Optional.empty()));
            StatusInquiryAttemptEntity.schedule(payment.id(), observedAt.plus(acceptanceWait))
                    .forEach(inquiries::insert);
        } else {
            var reason = evidence.kind() == EvidenceKind.PENDING
                    ? "INVALID_PROVIDER_ACCEPTANCE_EVIDENCE" : evidence.reasonCode();
            payment.transitionTo(PaymentStatus.UNKNOWN, reason, null);
            recordTransition(payment, PaymentStatus.SENT_TO_BILLER, PaymentStatus.UNKNOWN, reason,
                    evidence.evidenceRef().orElse(null), observedAt, evidence.correlationId());
            StatusInquiryAttemptEntity.schedule(payment.id(), observedAt).forEach(inquiries::insert);
        }
        return OutcomeDisposition.APPLIED;
    }

    private void applyFinancialOutcome(PaymentEntity payment, PaymentQuoteEntity quote, PaymentId paymentId,
            WalletPort.HoldId holdId, OutcomeEvidence evidence, PaymentStatus target, java.time.Instant now) {
        var priorStatus = payment.status();
        var evidenceReference = evidence.evidenceRef().orElseThrow();
        if (target == PaymentStatus.COMPLETED) {
            captureAndAwardCommission(payment, quote, paymentId, holdId, evidence, now);
            payment.transitionTo(PaymentStatus.COMPLETED, evidence.reasonCode(),
                    evidence.receiptReference().orElse(null));
            recordTransition(payment, priorStatus, PaymentStatus.COMPLETED, evidence.reasonCode(),
                    evidenceReference, now, evidence.correlationId());
            return;
        }
        var resultCode = customerResultCode(evidence);
        payment.transitionTo(PaymentStatus.FAILED, resultCode, null);
        recordTransition(payment, priorStatus, PaymentStatus.FAILED, evidence.reasonCode(),
                evidenceReference, now, evidence.correlationId());
        var release = wallet.release(new ReleaseCommand(paymentId, holdId,
                operation(payment.id(), "release"), evidenceActor(evidence)));
        appendMovementAudit(payment, release.value(), evidence, "PAYMENT_HOLD_RELEASED", now);
        payment.transitionTo(PaymentStatus.REFUNDED, resultCode, null);
        recordTransition(payment, PaymentStatus.FAILED, PaymentStatus.REFUNDED,
                evidence.reasonCode(), evidenceReference, now, evidence.correlationId());
    }

    private void captureAndAwardCommission(PaymentEntity payment, PaymentQuoteEntity quote, PaymentId paymentId,
            WalletPort.HoldId holdId, OutcomeEvidence evidence, java.time.Instant now) {
        var capture = wallet.capture(new CaptureCommand(paymentId, holdId,
                operation(payment.id(), "capture"), evidenceActor(evidence)));
        appendMovementAudit(payment, capture.value(), evidence, "PAYMENT_CAPTURED", now);
        if (accounts.get(new AccountId(payment.payerAccountId())).role() != AccountRole.AGENT) {
            return;
        }
        var acceptedFee = new FeeQuote(new com.paylink.paylink.catalog.api.CatalogPort.ServiceId(quote.serviceId()),
                quote.pricingBusinessDate(), quote.principal(), quote.fee(), quote.total(), quote.pricingEvidenceRef());
        var award = fees.calculateCommission(acceptedFee).amount();
        if (award.amount().signum() <= 0) {
            return;
        }
        var movement = wallet.creditCommission(new CommissionPosting(paymentId,
                new AccountId(payment.payerAccountId()),
                new com.paylink.paylink.shared.ContractIds.WalletId(payment.payerWalletId()), award,
                operation(payment.id(), "commission"), evidenceActor(evidence)));
        appendMovementAudit(payment, movement.value(), evidence, "AGENT_COMMISSION_AWARDED", now);
    }

    private static PaymentStatus target(EvidenceKind kind) {
        return switch (kind) {
            case CONFIRMED -> PaymentStatus.COMPLETED;
            case DEFINITIVELY_FAILED -> PaymentStatus.FAILED;
            case PENDING, UNCERTAIN -> null;
        };
    }

    private static String customerResultCode(OutcomeEvidence evidence) {
        if (evidence.billerCode().equals("AquaCo") && evidence.reasonCode().equals("amount-exceeds-bill")) {
            return "BILL_AMOUNT_EXCEEDED";
        }
        return evidence.reasonCode();
    }

    private ActorContext evidenceActor(OutcomeEvidence evidence) {
        // External evidence is applied by the trusted payment component; caller identity is not provider evidence.
        return new ActorContext.SystemActor("PAYMENT", evidence.correlationId());
    }

    private void recordTransition(PaymentEntity payment, PaymentStatus from, PaymentStatus to,
            String reason, String evidenceRef, java.time.Instant at,
            com.paylink.paylink.shared.ContractIds.CorrelationId correlationId) {
        states.transition(from, to);
        var sequence = history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id()).size() + 1;
        history.insert(new PaymentStatusHistoryEntity(payment.id(), sequence, from, to,
                reason, evidenceRef, at));
        var factId = UUID.nameUUIDFromBytes(("payment-outcome:" + payment.id() + ":" + to + ":" + evidenceRef)
                .getBytes(StandardCharsets.UTF_8));
        audit.append(new AuditFact(factId, new ActorContext.SystemActor("PAYMENT", correlationId),
                "PAYMENT_" + to, reason, at, "PAYMENT", payment.id().toString(), Optional.empty()));
    }

    private void appendMovementAudit(PaymentEntity payment, UUID movementId, OutcomeEvidence evidence,
            String action, java.time.Instant at) {
        var factId = UUID.nameUUIDFromBytes(("payment-outcome-movement:" + movementId + ":" + action)
                .getBytes(StandardCharsets.UTF_8));
        audit.append(new AuditFact(factId, evidenceActor(evidence), action, evidence.reasonCode(), at,
                "PAYMENT", payment.id().toString(), Optional.of(movementId)));
    }

    private PaymentStatusHistoryEntity lastHistory(UUID paymentId) {
        List<PaymentStatusHistoryEntity> entries = history.findByIdPaymentIdOrderByIdSequenceNoAsc(paymentId);
        return entries.get(entries.size() - 1);
    }

    private static OperationKey operation(UUID paymentId, String name) {
        return new OperationKey("payment:" + paymentId + ":" + name);
    }

    private void finishRecoveryAttempt(Optional<StatusInquiryAttemptEntity> recoveryAttempt,
            OutcomeEvidence evidence) {
        recoveryAttempt.ifPresent(attempt -> {
            if (attempt.finishedAt() == null && attempt.startedAt() != null) {
                var outcome = switch (evidence.kind()) {
                    case CONFIRMED -> StatusInquiryAttemptEntity.Outcome.CONFIRMED;
                    case DEFINITIVELY_FAILED -> StatusInquiryAttemptEntity.Outcome.DEFINITIVELY_FAILED;
                    case PENDING -> StatusInquiryAttemptEntity.Outcome.PENDING;
                    case UNCERTAIN -> StatusInquiryAttemptEntity.Outcome.UNCERTAIN;
                };
                attempt.finish(evidence.observedAt(), outcome, evidence.reasonCode(),
                        evidence.evidenceRef().orElse(null));
            }
        });
    }

    private static OutcomeResult result(OutcomeDisposition disposition, PaymentEntity payment,
            PaymentQuoteEntity quote) {
        PaymentView view = PaymentAdmissionService.view(payment, quote);
        return new OutcomeResult(disposition, view);
    }
}
