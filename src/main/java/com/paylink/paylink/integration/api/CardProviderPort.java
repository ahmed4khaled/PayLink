package com.paylink.paylink.integration.api;

import java.math.BigDecimal;
import java.util.Objects;

/** Narrow PayLink-owned boundary for card charge initiation and merchant-reference status lookup. */
public interface CardProviderPort {
    CardProviderResult charge(CardChargeRequest request);

    CardProviderResult lookup(String merchantReference);

    record CardChargeRequest(String merchantReference, BigDecimal amount, String syntheticCardReference) {
        public CardChargeRequest {
            Objects.requireNonNull(merchantReference);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(syntheticCardReference);
        }
    }

    record CardProviderResult(Outcome outcome, String providerTransactionReference, String reasonCode) {
        public CardProviderResult {
            Objects.requireNonNull(outcome);
            if (outcome == Outcome.CONFIRMED && (providerTransactionReference == null
                    || providerTransactionReference.isBlank())) {
                throw new IllegalArgumentException("Confirmed charge must include a provider reference");
            }
        }
    }

    enum Outcome { CONFIRMED, DECLINED, UNKNOWN, NOT_FOUND }
}
