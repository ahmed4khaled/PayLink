package com.paylink.paylink.payments.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;

import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "payment_quotes")
@Immutable
class PaymentQuoteEntity {
    @Id
    @Column(name = "quote_id")
    private UUID id;

    @Column(name = "payer_account_id", nullable = false)
    private UUID payerAccountId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(name = "biller_id", nullable = false)
    private UUID billerId;

    @Column(name = "biller_code", nullable = false, length = 64)
    private String billerCode;

    @Column(name = "provider_service_code", nullable = false, length = 64)
    private String providerServiceCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "subscriber_fields", nullable = false)
    private Map<String, String> subscriberFields;

    @Column(name = "principal", nullable = false, precision = 18, scale = 2)
    private BigDecimal principal;

    @Column(name = "fee", nullable = false, precision = 18, scale = 2)
    private BigDecimal fee;

    @Column(name = "total", nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "pricing_business_date", nullable = false)
    private LocalDate pricingBusinessDate;

    @Column(name = "pricing_evidence_ref", nullable = false, length = 128)
    private String pricingEvidenceRef;

    @Column(name = "inquiry_evidence_ref", nullable = false, length = 128)
    private String inquiryEvidenceRef;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected PaymentQuoteEntity() {
    }

    PaymentQuoteEntity(UUID id, UUID payerAccountId, UUID serviceId, UUID billerId, String billerCode,
            String providerServiceCode, Map<String, String> subscriberFields, Money principal, Money fee, Money total,
            LocalDate pricingBusinessDate, String pricingEvidenceRef, String inquiryEvidenceRef,
            Instant createdAt, Instant expiresAt) {
        ContractValues.total(principal, fee, total);
        this.id = id;
        this.payerAccountId = payerAccountId;
        this.serviceId = serviceId;
        this.billerId = billerId;
        this.billerCode = billerCode;
        this.providerServiceCode = providerServiceCode;
        this.subscriberFields = ContractValues.subscriberFields(subscriberFields);
        this.principal = principal.amount();
        this.fee = fee.amount();
        this.total = total.amount();
        this.currency = total.currency().getCurrencyCode();
        this.pricingBusinessDate = pricingBusinessDate;
        this.pricingEvidenceRef = pricingEvidenceRef;
        this.inquiryEvidenceRef = inquiryEvidenceRef;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    UUID id() {
        return id;
    }

    UUID payerAccountId() {
        return payerAccountId;
    }

    UUID serviceId() {
        return serviceId;
    }

    UUID billerId() {
        return billerId;
    }

    String billerCode() {
        return billerCode;
    }

    String providerServiceCode() {
        return providerServiceCode;
    }

    Map<String, String> subscriberFields() {
        return Map.copyOf(subscriberFields);
    }

    Money principal() {
        return new Money(principal, Currency.getInstance(currency));
    }

    Money fee() {
        return new Money(fee, Currency.getInstance(currency));
    }

    Money total() {
        return new Money(total, Currency.getInstance(currency));
    }

    LocalDate pricingBusinessDate() {
        return pricingBusinessDate;
    }

    String pricingEvidenceRef() {
        return pricingEvidenceRef;
    }

    String inquiryEvidenceRef() {
        return inquiryEvidenceRef;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant expiresAt() {
        return expiresAt;
    }
}
