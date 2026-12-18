package com.paylink.paylink.fees.api;

import java.time.LocalDate;
import java.util.Objects;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** Calculation only. Wallet owns posting, including eligible positive commission awards. */
public interface FeePort {
    /**
     * Returns the calculated fee and exact principal-plus-fee total for the supplied business date.
     *
     * @throws IllegalStateException if pricing configuration is missing or ambiguous
     */
    FeeQuote quote(ServiceId serviceId, Money principal, LocalDate businessDate);

    /** Calculates the award from the accepted fee quote. A zero plan does not imply a ledger posting. */
    CommissionPlan calculateCommission(FeeQuote acceptedFeeQuote);

    record FeeQuote(ServiceId serviceId, LocalDate businessDate, Money principal,
            Money fee, Money total, String pricingEvidenceRef) {
        public FeeQuote {
            Objects.requireNonNull(serviceId);
            Objects.requireNonNull(businessDate);
            ContractValues.total(principal, fee, total);
            ContractValues.token(pricingEvidenceRef, 128);
        }
    }

    record CommissionPlan(Money amount, String pricingEvidenceRef) {
        public CommissionPlan {
            ContractValues.egp(amount);
            ContractValues.token(pricingEvidenceRef, 128);
        }
    }
}
