package com.paylink.paylink.fraud.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudDecision;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.fraud.configuration.FraudProperties;
import com.paylink.paylink.fraud.domain.FraudPolicy.AmountBasis;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Fraud's persisted qualifying-attempt evidence and pure policy evaluation. */
@Service
@Lazy
class FraudService implements FraudPort {
    private static final List<String> REJECTION_PRIORITY = List.of("ACCOUNT_BLOCKED", "VELOCITY_LIMIT_EXCEEDED",
            "PAYMENT_BELOW_MINIMUM", "PAYMENT_ABOVE_MAXIMUM", "DAILY_LIMIT_EXCEEDED");

    private final PaymentAttemptRepository attempts;
    private final FraudPolicy policy;
    private final FraudProperties properties;

    FraudService(PaymentAttemptRepository attempts, FraudPolicy policy, FraudProperties properties) {
        this.attempts = attempts;
        this.policy = policy;
        this.properties = properties;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AttemptSnapshot recordAttempt(AttemptContext context) {
        var at = databaseTime(context.attemptedAt());
        var attemptId = UUID.randomUUID();
        attempts.insert(new PaymentAttemptEntity(attemptId, context.paymentId().value(),
                context.payerId().value(), at));
        return new AttemptSnapshot(attemptId, context.payerId(), at);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public FraudDecision evaluate(FraudContext context) {
        var at = databaseTime(context.attempt().attemptedAt());
        var lowerBound = at.minus(properties.rollingWindow());
        if (!lowerBound.equals(databaseTime(lowerBound))) {
            lowerBound = databaseTime(lowerBound);
        }
        int count = Math.toIntExact(attempts.countInWindow(context.attempt().payerId().value(), lowerBound, at));
        var rejected = policy.evaluate(context, AmountBasis.PRINCIPAL, AmountBasis.TOTAL, count).stream()
                .filter(Rejected.class::isInstance).map(Rejected.class::cast).toList();
        if (rejected.isEmpty()) {
            return new Approved();
        }
        var reason = rejected.stream().min(Comparator.comparingInt(value -> priority(value.reasonCode())))
                .orElseThrow();
        var blockUntil = rejected.stream().filter(value -> value.reasonCode().equals("VELOCITY_LIMIT_EXCEEDED"))
                .flatMap(value -> value.requestedBlockUntil().stream()).findFirst();
        return new Rejected(reason.reasonCode(), blockUntil);
    }

    private static int priority(String reason) {
        int priority = REJECTION_PRIORITY.indexOf(reason);
        return priority < 0 ? REJECTION_PRIORITY.size() : priority;
    }

    private static Instant databaseTime(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
