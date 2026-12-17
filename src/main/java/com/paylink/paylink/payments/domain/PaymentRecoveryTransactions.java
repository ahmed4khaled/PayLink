package com.paylink.paylink.payments.domain;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persists recovery schedules and fenced status-inquiry claims without provider I/O. */
@Service
public class PaymentRecoveryTransactions {
    private final PaymentRepository payments;
    private final PaymentQuoteRepository quotes;
    private final PaymentStatusHistoryRepository history;
    private final StatusInquiryAttemptRepository attempts;
    private final AuditPort audit;
    private final Clock clock;
    private final Duration claimLease;
    private final Duration dispatchStaleAfter;
    private final int batchSize;

    PaymentRecoveryTransactions(PaymentRepository payments, PaymentQuoteRepository quotes,
            PaymentStatusHistoryRepository history, StatusInquiryAttemptRepository attempts, AuditPort audit,
            Clock clock, @Value("${paylink.payment.recovery-claim-lease:PT2M}") Duration claimLease,
            @Value("${paylink.payment.dispatch-stale-after:PT15S}") Duration dispatchStaleAfter,
            @Value("${paylink.payment.recovery.batch-size:50}") int batchSize,
            List<BillerAdapter> adapters) {
        this.payments = payments;
        this.quotes = quotes;
        this.history = history;
        this.attempts = attempts;
        this.audit = audit;
        this.clock = clock;
        this.claimLease = positive(claimLease, "recovery claim lease");
        this.dispatchStaleAfter = positive(dispatchStaleAfter, "dispatch stale interval");
        var maxSubmissionTimeout = maximumTimeout(adapters, BillerAdapter::paymentSubmissionTimeout,
                "provider payment submission timeout");
        var maxStatusTimeout = maximumTimeout(adapters, BillerAdapter::statusQueryTimeout,
                "provider status query timeout");
        if (this.dispatchStaleAfter.compareTo(maxSubmissionTimeout) <= 0) {
            throw new IllegalArgumentException("dispatch stale interval must exceed every provider payment timeout");
        }
        if (this.claimLease.compareTo(maxStatusTimeout) <= 0) {
            throw new IllegalArgumentException("recovery claim lease must exceed every provider status query timeout");
        }
        if (batchSize < 1 || batchSize > 500) {
            throw new IllegalArgumentException("recovery batch size must be between 1 and 500");
        }
        this.batchSize = batchSize;
    }

    @Transactional(readOnly = true)
    public List<StatusInquiryAttemptEntity.Id> dueIds() {
        return attempts.findDueIds(Set.of(PaymentStatus.UNKNOWN, PaymentStatus.SENT_TO_BILLER),
                clock.instant(), PageRequest.of(0, batchSize));
    }

    @Transactional(readOnly = true)
    public List<PaymentReference> unclaimedReferences() {
        return payments.findReferencesByStatus(PaymentStatus.FUNDS_HELD, PageRequest.of(0, batchSize)).stream()
                .map(PaymentReference::new).toList();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<InquiryClaim> claim(StatusInquiryAttemptEntity.Id id) {
        // Match outcome processing's payment-first lock order.
        var payment = payments.findForUpdate(id.paymentId()).orElse(null);
        if (payment == null) {
            return Optional.empty();
        }
        var paymentAttempts = attempts.findAllForPaymentForUpdate(id.paymentId());
        var attempt = paymentAttempts.stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
        if (attempt == null || attempt.finishedAt() != null) {
            return Optional.empty();
        }
        var now = clock.instant();
        if (payment.status() != PaymentStatus.UNKNOWN && payment.status() != PaymentStatus.SENT_TO_BILLER) {
            return Optional.empty();
        }
        if (attempt.dueAt().isAfter(now)) {
            return Optional.empty();
        }
        for (var prior : paymentAttempts) {
            if (prior.finishedAt() != null) {
                continue;
            }
            if (prior.hasActiveLease(now)) {
                return Optional.empty();
            }
            if (prior.startedAt() != null) {
                // An expired worker consumed this bounded attempt. Do not repeat it automatically.
                prior.finish(now, StatusInquiryAttemptEntity.Outcome.UNCERTAIN, "INQUIRY_CLAIM_EXPIRED", null);
                if (prior.id().equals(id)) {
                    return Optional.empty();
                }
                continue;
            }
            if (prior.id().attemptNo() < id.attemptNo()) {
                // When several scheduled attempts are overdue, consume them in order.
                return Optional.empty();
            }
        }
        if (attempt.startedAt() != null) {
            return Optional.empty();
        }
        attempt.claim(now, now.plus(claimLease));
        var quote = quotes.findByIdAndPayerAccountId(payment.quoteId(), payment.payerAccountId())
                .orElseThrow(() -> new IllegalStateException("Recoverable payment has no accepted quote"));
        if (payment.providerCorrelation() == null) {
            throw new IllegalStateException("Recoverable payment has no stable provider correlation");
        }
        return Optional.of(new InquiryClaim(id, new PaymentReference(payment.publicReference()),
                quote.billerCode(), new ProviderCorrelation(payment.providerCorrelation())));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(StatusInquiryAttemptEntity.Id id, StatusInquiryAttemptEntity.Outcome outcome,
            String reason, String evidence) {
        var attempt = attempts.findForUpdate(id).orElse(null);
        if (attempt != null && attempt.finishedAt() == null && attempt.startedAt() != null) {
            attempt.finish(clock.instant(), outcome, reason, evidence);
        }
    }

    @Transactional(readOnly = true)
    public List<UUID> staleDispatchIds() {
        var now = clock.instant();
        return payments.findStaleDispatchIds(PaymentStatus.SENT_TO_BILLER, now.minus(dispatchStaleAfter),
                PageRequest.of(0, batchSize));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean moveStaleDispatchToUnknown(UUID id) {
        var now = clock.instant();
        var payment = payments.findForUpdate(id).orElse(null);
        if (payment == null || payment.status() != PaymentStatus.SENT_TO_BILLER
                || payment.dispatchClaimedAt() == null
                || payment.dispatchClaimedAt().isAfter(now.minus(dispatchStaleAfter))
                || attempts.existsById(new StatusInquiryAttemptEntity.Id(id, 1))) {
            return false;
        }
        payment.transitionTo(PaymentStatus.UNKNOWN, "DISPATCH_RECOVERY_REQUIRED", null);
        var sequence = history.findByIdPaymentIdOrderByIdSequenceNoAsc(id).size() + 1;
        history.insert(new PaymentStatusHistoryEntity(id, sequence, PaymentStatus.SENT_TO_BILLER,
                PaymentStatus.UNKNOWN, "DISPATCH_RECOVERY_REQUIRED", null, now));
        StatusInquiryAttemptEntity.schedule(id, now).forEach(attempts::insert);
        var correlationId = new CorrelationId(UUID.nameUUIDFromBytes(
                ("payment-recovery:" + id).getBytes(StandardCharsets.UTF_8)));
        var factId = UUID.nameUUIDFromBytes(("payment-dispatch-recovered:" + id)
                .getBytes(StandardCharsets.UTF_8));
        audit.append(new AuditFact(factId, new ActorContext.SystemActor("PAYMENT", correlationId),
                "PAYMENT_UNKNOWN", "DISPATCH_RECOVERY_REQUIRED", now, "PAYMENT", id.toString(),
                Optional.empty()));
        return true;
    }

    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static Duration maximumTimeout(List<BillerAdapter> adapters, Function<BillerAdapter, Duration> timeout,
            String name) {
        if (adapters == null || adapters.isEmpty()) {
            throw new IllegalArgumentException("At least one biller adapter is required for recovery timeout checks");
        }
        return adapters.stream().map(timeout).map(value -> positive(value, name)).max(Duration::compareTo)
                .orElseThrow();
    }

    public record InquiryClaim(StatusInquiryAttemptEntity.Id id, PaymentReference reference,
            String billerCode, ProviderCorrelation correlation) {
        public PaymentId paymentId() { return new PaymentId(id.paymentId()); }
    }
}
