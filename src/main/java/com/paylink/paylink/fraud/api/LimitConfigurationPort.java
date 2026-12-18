package com.paylink.paylink.fraud.api;

import java.util.Objects;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** Versioned, audited owner boundary for runtime payment limits. */
public interface LimitConfigurationPort {
    /** Reads and locks one coherent configuration snapshot in the caller's admission transaction. */
    LimitSnapshot limitsFor(VerificationLevel level);

    LimitConfiguration current();

    LimitConfiguration update(Update change, ActorContext actor);

    record LimitConfiguration(long version, Money basicDailyLimit, Money verifiedDailyLimit,
            Money singleMinimum, Money singleMaximum) {
        public LimitConfiguration {
            if (version < 1) {
                throw new IllegalArgumentException("Configuration version must be positive");
            }
            validate(basicDailyLimit, verifiedDailyLimit, singleMinimum, singleMaximum);
        }

        public LimitSnapshot forLevel(VerificationLevel level) {
            Objects.requireNonNull(level);
            var dailyLimit = switch (level) {
                case BASIC -> basicDailyLimit;
                case VERIFIED -> verifiedDailyLimit;
            };
            return new LimitSnapshot(singleMinimum, singleMaximum, dailyLimit);
        }
    }

    record Update(long expectedVersion, Money basicDailyLimit, Money verifiedDailyLimit,
            Money singleMinimum, Money singleMaximum) {
        public Update {
            if (expectedVersion < 1) {
                throw new IllegalArgumentException("Expected configuration version must be positive");
            }
            validate(basicDailyLimit, verifiedDailyLimit, singleMinimum, singleMaximum);
        }
    }

    private static void validate(Money basicDailyLimit, Money verifiedDailyLimit,
            Money singleMinimum, Money singleMaximum) {
        ContractValues.positiveEgp(basicDailyLimit);
        ContractValues.positiveEgp(verifiedDailyLimit);
        ContractValues.positiveEgp(singleMinimum);
        ContractValues.positiveEgp(singleMaximum);
        if (singleMinimum.amount().compareTo(singleMaximum.amount()) > 0) {
            throw new IllegalArgumentException("Single-payment minimum must not exceed maximum");
        }
    }
}
