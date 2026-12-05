package com.paylink.paylink.fraud.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountId;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

public interface FraudPort {
    /** Records a distinct attempt after replay resolution and within the caller's admission transaction. */
    AttemptSnapshot recordAttempt(AttemptContext context);

    /**
     * Fraud obtains the qualifying-attempt count from its own attempts under the payer account lock.
     * The applicable policy defines qualification and the observation window. Any requested block is
     * passed to an Accounts-owned command when that command and policy are reviewed.
     */
    FraudDecision evaluate(FraudContext context);

    record AttemptContext(AccountId payerId, PaymentId paymentId, Instant attemptedAt) {
        public AttemptContext {
            Objects.requireNonNull(payerId);
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(attemptedAt);
        }
    }

    record AttemptSnapshot(UUID attemptId, AccountId payerId, Instant attemptedAt) {
        public AttemptSnapshot {
            ContractValues.id(attemptId);
            Objects.requireNonNull(payerId);
            Objects.requireNonNull(attemptedAt);
        }
    }

    record LimitSnapshot(Money singleMinimum, Money singleMaximum, Money dailyLimit) {
        public LimitSnapshot {
            ContractValues.positiveEgp(singleMinimum);
            ContractValues.positiveEgp(singleMaximum);
            ContractValues.positiveEgp(dailyLimit);
            if (singleMinimum.amount().compareTo(singleMaximum.amount()) > 0) {
                throw new IllegalArgumentException("Invalid single payment bounds");
            }
        }
    }

    record FraudContext(AccountSnapshot account, AttemptSnapshot attempt, Money principal,
            Money fee, Money dailyExposure, LimitSnapshot limits, LocalDate businessDate) {
        public FraudContext {
            Objects.requireNonNull(account);
            Objects.requireNonNull(attempt);
            ContractValues.split(principal, fee);
            ContractValues.egp(dailyExposure);
            Objects.requireNonNull(limits);
            Objects.requireNonNull(businessDate);
            if (!account.account().accountId().equals(attempt.payerId())) {
                throw new IllegalArgumentException("Attempt must belong to the locked payer");
            }
        }
    }

    sealed interface FraudDecision permits Approved, Rejected {
    }

    record Approved() implements FraudDecision {
    }

    record Rejected(String reasonCode, Optional<Instant> requestedBlockUntil) implements FraudDecision {
        public Rejected {
            ContractValues.token(reasonCode, 64);
            Objects.requireNonNull(requestedBlockUntil);
        }
    }
}
