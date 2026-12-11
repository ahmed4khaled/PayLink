package com.paylink.paylink.payments.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.shared.Money;

final class DailyExposureService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Cairo");
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final BigDecimal ZERO_TOTAL = new BigDecimal("0.00");
    private static final Set<PaymentStatus> OCCUPIED_STATUSES = Set.of(PaymentStatus.FUNDS_HELD,
            PaymentStatus.SENT_TO_BILLER, PaymentStatus.UNKNOWN, PaymentStatus.COMPLETED, PaymentStatus.FAILED);

    private final PaymentRepository payments;

    DailyExposureService(PaymentRepository payments) {
        this.payments = payments;
    }

    /**
     * Existing exposure for the trusted payer and original Cairo admission date. Payment and Wallet
     * must commit holds and releases with the corresponding status transitions. Admission callers
     * read exposure inside their transaction under the real payer admission lock.
     */
    Money dailyExposure(UUID payerAccountId, LocalDate admissionDate) {
        Objects.requireNonNull(payerAccountId, "payerAccountId");
        var start = admissionDate.atStartOfDay(BUSINESS_ZONE).toInstant();
        var end = admissionDate.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant();
        var total = payments.sumAcceptedTotals(payerAccountId, start, end, OCCUPIED_STATUSES).orElse(ZERO_TOTAL);
        return new Money(total, EGP);
    }
}
