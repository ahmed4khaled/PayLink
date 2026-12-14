package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Persists immutable payment quotes in a short transaction. */
@Component
public class PaymentQuotePersistence {
    private final PaymentQuoteRepository quotes;

    public PaymentQuotePersistence(PaymentQuoteRepository quotes) {
        this.quotes = Objects.requireNonNull(quotes, "quotes");
    }

    @Transactional
    public void persist(NewQuote quote) {
        Objects.requireNonNull(quote, "quote");
        var entity = new PaymentQuoteEntity(
                quote.quoteId().value(),
                quote.payerAccountId().value(),
                quote.serviceId().value(),
                quote.billerId(),
                quote.billerCode(),
                quote.providerServiceCode(),
                quote.subscriberFields(),
                quote.principal(),
                quote.fee(),
                quote.total(),
                quote.pricingBusinessDate(),
                quote.pricingEvidenceRef(),
                quote.inquiryEvidenceRef(),
                quote.createdAt(),
                quote.expiresAt());
        quotes.insert(entity);
    }

    /** Immutable persistence command carrying all required V5 quote snapshot fields. */
    public record NewQuote(
            QuoteId quoteId,
            AccountId payerAccountId,
            ServiceId serviceId,
            UUID billerId,
            String billerCode,
            String providerServiceCode,
            Map<String, String> subscriberFields,
            Money principal,
            Money fee,
            Money total,
            LocalDate pricingBusinessDate,
            String pricingEvidenceRef,
            String inquiryEvidenceRef,
            Instant createdAt,
            Instant expiresAt) {

        public NewQuote {
            Objects.requireNonNull(quoteId);
            Objects.requireNonNull(payerAccountId);
            Objects.requireNonNull(serviceId);
            ContractValues.id(billerId);
            ContractValues.token(billerCode, 64);
            ContractValues.token(providerServiceCode, 64);
            subscriberFields = ContractValues.subscriberFields(subscriberFields);
            ContractValues.total(principal, fee, total);
            Objects.requireNonNull(pricingBusinessDate);
            ContractValues.token(pricingEvidenceRef, 128);
            ContractValues.token(inquiryEvidenceRef, 128);
            Objects.requireNonNull(createdAt);
            Objects.requireNonNull(expiresAt);
            if (!expiresAt.isAfter(createdAt)) {
                throw new IllegalArgumentException("Quote expiry must be after creation");
            }
        }
    }
}
