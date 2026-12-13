package com.paylink.paylink.fraud.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudDecision;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.fraud.configuration.FraudProperties;
import com.paylink.paylink.shared.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Fraud's production adapter. Payment must call it after locking the payer in its transaction. */
@Service
class FraudService implements FraudPort {
    private static final List<String> REJECTION_PRIORITY = List.of(
            "ACCOUNT_BLOCKED", "VELOCITY_LIMIT_EXCEEDED", "PAYMENT_BELOW_MINIMUM",
            "PAYMENT_ABOVE_MAXIMUM", "DAILY_LIMIT_EXCEEDED");

    private final PaymentAttemptRepository attempts;
    private final FraudPolicy policy;
    private final FraudProperties properties;

    FraudService(PaymentAttemptRepository attempts, FraudPolicy policy, FraudProperties properties) {
        this.attempts = attempts;
        this.policy = policy;
        this.properties = properties;
    }

    /** The caller resolves replay and conflict and locks the payer before recording this valid attempt. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AttemptSnapshot recordAttempt(AttemptContext context) {
        var attemptedAt = PaymentAttemptEntity.databaseTime(context.attemptedAt());
        var attemptId = UUID.randomUUID();
        attempts.insert(new PaymentAttemptEntity(attemptId, context.paymentId().value(),
                context.payerId().value(), attemptedAt));
        return new AttemptSnapshot(attemptId, context.payerId(), attemptedAt);
    }

    /** The caller owns admission serialization and supplies authoritative account and exposure facts. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public FraudDecision evaluate(FraudContext context) {
        var currentTime = PaymentAttemptEntity.databaseTime(context.attempt().attemptedAt());
        var configuredLimits = properties.limitsFor(context.account().account().verificationLevel());
        if (!sameLimits(configuredLimits, context.limits())) {
            throw new IllegalArgumentException("FraudContext limits must match configured FraudProperties");
        }

        var normalizedAttempt = new AttemptSnapshot(context.attempt().attemptId(), context.attempt().payerId(),
                currentTime);
        var normalizedContext = new FraudContext(context.account(), normalizedAttempt, context.principal(),
                context.fee(), context.dailyExposure(), configuredLimits, context.businessDate());
        var exactWindowStart = currentTime.minus(properties.rollingWindow());
        var windowStart = PaymentAttemptEntity.databaseTime(exactWindowStart);
        var qualifyingAttempts = Math.toIntExact(attempts.countInWindow(
                context.attempt().payerId().value(), windowStart, currentTime));

        // Keep every policy result available here; FraudPort intentionally returns only one safe reason.
        Set<FraudDecision> decisions = policy.evaluate(normalizedContext, FraudPolicy.AmountBasis.PRINCIPAL,
                FraudPolicy.AmountBasis.TOTAL, qualifyingAttempts);
        if (decisions.stream().anyMatch(Approved.class::isInstance)) {
            return new Approved();
        }
        var selectedReason = REJECTION_PRIORITY.stream()
                .map(reason -> rejection(decisions, reason))
                .flatMap(Optional::stream)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Fraud policy returned no applicable decision"));
        var requestedBlockUntil = rejection(decisions, "VELOCITY_LIMIT_EXCEEDED")
                .flatMap(Rejected::requestedBlockUntil);
        return new Rejected(selectedReason.reasonCode(), requestedBlockUntil);
    }

    private static Optional<Rejected> rejection(Set<FraudDecision> decisions, String reason) {
        return decisions.stream()
                .filter(Rejected.class::isInstance)
                .map(Rejected.class::cast)
                .filter(decision -> decision.reasonCode().equals(reason))
                .findFirst();
    }

    private static boolean sameLimits(LimitSnapshot configured, LimitSnapshot supplied) {
        return sameMoney(configured.singleMinimum(), supplied.singleMinimum())
                && sameMoney(configured.singleMaximum(), supplied.singleMaximum())
                && sameMoney(configured.dailyLimit(), supplied.dailyLimit());
    }

    private static boolean sameMoney(Money left, Money right) {
        return left.currency().equals(right.currency())
                && left.amount().compareTo(right.amount()) == 0;
    }
}
