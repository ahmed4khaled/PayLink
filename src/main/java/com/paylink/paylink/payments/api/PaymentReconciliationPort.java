package com.paylink.paylink.payments.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.shared.ContractValues;

/** Read-only Payment-owned snapshot boundary for reconciliation; never applies an outcome. */
public interface PaymentReconciliationPort {
    List<PaymentSnapshot> findInWindow(String providerCode, Instant fromInclusive, Instant toExclusive,
            Set<PaymentState> includedStates);

    record PaymentSnapshot(PaymentReference reference, String providerCode,
            Optional<ProviderCorrelation> providerCorrelation, PaymentState state,
            BigDecimal providerAmount, Currency currency, Instant admittedAt) {
        public PaymentSnapshot {
            Objects.requireNonNull(reference);
            ContractValues.token(providerCode, 64);
            Objects.requireNonNull(providerCorrelation);
            Objects.requireNonNull(state);
            Objects.requireNonNull(providerAmount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(admittedAt);
            if (providerAmount.signum() <= 0 || providerAmount.precision() > 38 || providerAmount.scale() > 18
                    || providerAmount.precision() - providerAmount.scale() > 20) {
                throw new IllegalArgumentException("providerAmount must be positive and exactly storable");
            }
        }
    }
}
