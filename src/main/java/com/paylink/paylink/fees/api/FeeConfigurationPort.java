package com.paylink.paylink.fees.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.shared.ContractValues;

/** Versioned owner boundary for runtime base-fee rule changes. */
public interface FeeConfigurationPort {
    FeeRuleView configureRule(RuleChange change, ActorContext actor);

    enum FeeKind { FIXED, PERCENTAGE, TIERED }

    record RuleChange(ServiceId serviceId, Optional<UUID> expectedActiveRuleId, FeeKind kind,
            Optional<BigDecimal> fixedFee, Optional<BigDecimal> percentageRate,
            Optional<BigDecimal> minimumFee, List<TierChange> tiers) {
        public RuleChange {
            Objects.requireNonNull(serviceId);
            Objects.requireNonNull(expectedActiveRuleId);
            expectedActiveRuleId.ifPresent(ContractValues::id);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(fixedFee);
            Objects.requireNonNull(percentageRate);
            Objects.requireNonNull(minimumFee);
            tiers = List.copyOf(tiers);
        }
    }

    record TierChange(Optional<BigDecimal> upperBound, BigDecimal fee) {
        public TierChange {
            Objects.requireNonNull(upperBound);
            Objects.requireNonNull(fee);
        }
    }

    record FeeRuleView(UUID ruleId, ServiceId serviceId, FeeKind kind) {
        public FeeRuleView {
            ContractValues.id(ruleId);
            Objects.requireNonNull(serviceId);
            Objects.requireNonNull(kind);
        }
    }
}
