package com.paylink.paylink.fraud.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.FraudContext;
import com.paylink.paylink.fraud.api.FraudPort.FraudDecision;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.shared.Money;

/** Evaluates the admission facts and policies supplied by Fraud's future coordinator. */
final class FraudPolicy {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Cairo");

    private final int maximumQualifyingAttempts;
    private final Duration velocityBlockDuration;

    FraudPolicy(int maximumQualifyingAttempts, Duration velocityBlockDuration) {
        this.maximumQualifyingAttempts = maximumQualifyingAttempts;
        this.velocityBlockDuration = velocityBlockDuration;
    }

    /**
     * Returns one approval or all independently applicable rejections with no precedence.
     * The caller supplies both amount bases and the observed qualifying count at the attempt instant.
     */
    Set<FraudDecision> evaluate(FraudContext context, AmountBasis singleBasis, AmountBasis dailyBasis,
            int qualifyingAttempts) {
        if (qualifyingAttempts < 0) {
            throw new IllegalArgumentException("Qualifying attempt count cannot be negative");
        }
        var attemptedAt = context.attempt().attemptedAt();
        if (!LocalDate.ofInstant(attemptedAt, BUSINESS_ZONE).equals(context.businessDate())) {
            throw new IllegalArgumentException("Business date must match the current attempt in Africa/Cairo");
        }

        var rejections = new HashSet<Rejected>();
        if (context.account().blockStatus() == AdmissionBlockStatus.BLOCKED) {
            rejections.add(rejection("ACCOUNT_BLOCKED"));
        }
        var limits = context.limits();
        var singleAmount = singleBasis.amount(context).amount();
        if (singleAmount.compareTo(limits.singleMinimum().amount()) < 0) {
            rejections.add(rejection("PAYMENT_BELOW_MINIMUM"));
        } else if (singleAmount.compareTo(limits.singleMaximum().amount()) > 0) {
            rejections.add(rejection("PAYMENT_ABOVE_MAXIMUM"));
        }
        var projectedExposure = context.dailyExposure().add(dailyBasis.amount(context));
        if (projectedExposure.amount().compareTo(limits.dailyLimit().amount()) > 0) {
            rejections.add(rejection("DAILY_LIMIT_EXCEEDED"));
        }
        if (context.account().blockStatus() == AdmissionBlockStatus.CLEAR
                && qualifyingAttempts > maximumQualifyingAttempts) {
            rejections.add(new Rejected("VELOCITY_LIMIT_EXCEEDED",
                    Optional.of(attemptedAt.plus(velocityBlockDuration))));
        }
        return rejections.isEmpty() ? Set.of(new Approved()) : Set.copyOf(rejections);
    }

    private static Rejected rejection(String reason) {
        return new Rejected(reason, Optional.empty());
    }

    enum AmountBasis {
        PRINCIPAL,
        TOTAL;

        private Money amount(FraudContext context) {
            return switch (this) {
                case PRINCIPAL -> context.principal();
                case TOTAL -> context.principal().add(context.fee());
            };
        }
    }
}
