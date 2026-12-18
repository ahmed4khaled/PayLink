package com.paylink.paylink.fees.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** Immutable configured fee rules. Calculated amounts follow D10's EGP precision and rounding. */
public sealed interface FeeRule permits FeeRule.Fixed, FeeRule.Percentage, FeeRule.Tiered {
    Currency EGP = Currency.getInstance("EGP");

    Money calculate(Money principal);

    record Fixed(Money fee, String evidenceReference) implements FeeRule {
        public Fixed {
            ContractValues.egp(fee);
            ContractValues.token(evidenceReference, 128);
        }

        @Override
        public Money calculate(Money principal) {
            ContractValues.positiveEgp(principal);
            return fee;
        }
    }

    /** The rate is a fraction, so 0.015 represents 1.5 percent. */
    record Percentage(BigDecimal rate, Money minimumFee, String evidenceReference) implements FeeRule {
        public Percentage {
            Objects.requireNonNull(rate);
            if (rate.signum() < 0) {
                throw new IllegalArgumentException("Percentage rate must be non-negative");
            }
            ContractValues.egp(minimumFee);
            ContractValues.token(evidenceReference, 128);
        }

        @Override
        public Money calculate(Money principal) {
            ContractValues.positiveEgp(principal);
            var amount = principal.amount().multiply(rate).setScale(2, RoundingMode.HALF_UP);
            if (amount.compareTo(minimumFee.amount()) < 0) {
                amount = minimumFee.amount();
            }
            var fee = new Money(amount, EGP);
            ContractValues.egp(fee);
            return fee;
        }
    }

    /** Tier upper bounds are inclusive. An empty bound denotes an open-ended tier. */
    record Tiered(List<Tier> tiers, String evidenceReference) implements FeeRule {
        public Tiered {
            Objects.requireNonNull(tiers);
            ContractValues.token(evidenceReference, 128);
            var ordered = tiers.stream().map(Objects::requireNonNull)
                    .sorted(Comparator.comparing(tier -> tier.upperBound().orElse(null),
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            if (ordered.isEmpty()) {
                throw new IllegalArgumentException("A tiered rule requires at least one tier");
            }
            BigDecimal previous = null;
            for (int index = 0; index < ordered.size(); index++) {
                var tier = ordered.get(index);
                ContractValues.egp(tier.fee());
                if (tier.upperBound().isEmpty()) {
                    if (index != ordered.size() - 1) {
                        throw new IllegalArgumentException("Open-ended tier must be last");
                    }
                } else {
                    var bound = tier.upperBound().orElseThrow();
                    if (bound.signum() <= 0 || bound.scale() > 2) {
                        throw new IllegalArgumentException("Tier bounds must be positive and increasing");
                    }
                    ContractValues.egp(new Money(bound, EGP));
                    if (previous != null && bound.compareTo(previous) <= 0) {
                        throw new IllegalArgumentException("Tier bounds must be positive and increasing");
                    }
                    previous = bound;
                }
            }
            tiers = List.copyOf(ordered);
        }

        @Override
        public Money calculate(Money principal) {
            ContractValues.positiveEgp(principal);
            return tiers.stream()
                    .filter(tier -> tier.upperBound().isEmpty()
                            || principal.amount().compareTo(tier.upperBound().orElseThrow()) <= 0)
                    .findFirst()
                    .map(Tier::fee)
                    .orElseThrow(() -> new IllegalStateException("Fee tiers do not cover the principal"));
        }
    }

    record Tier(Optional<BigDecimal> upperBound, Money fee) {
        public Tier {
            Objects.requireNonNull(upperBound);
            Objects.requireNonNull(fee);
        }
    }
}
