package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;

class DailyExposureServiceTests {
    private static final Currency EGP = Currency.getInstance("EGP");

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final DailyExposureService exposure = new DailyExposureService(payments);

    @Test
    void suppliesTheCairoDayAndQualifyingStatesAndPreservesTheExactTotal() {
        var payer = UUID.randomUUID();
        var day = LocalDate.of(2026, 4, 24);
        var cairoStart = Instant.parse("2026-04-23T22:00:00Z");
        var cairoNextStart = Instant.parse("2026-04-24T21:00:00Z");
        var occupied = Set.of(PaymentStatus.FUNDS_HELD, PaymentStatus.SENT_TO_BILLER, PaymentStatus.UNKNOWN,
                PaymentStatus.COMPLETED, PaymentStatus.FAILED);
        var exactTotal = new BigDecimal("9999999999999900.01");
        when(payments.sumAcceptedTotals(payer, cairoStart, cairoNextStart, occupied)).thenReturn(Optional.of(exactTotal));

        assertEquals(new Money(exactTotal, EGP), exposure.dailyExposure(payer, day));
    }

    @Test
    void returnsZeroEgpForAnEmptyAggregate() {
        when(payments.sumAcceptedTotals(any(), any(), any(), any())).thenReturn(Optional.empty());

        assertEquals(new Money(new BigDecimal("0.00"), EGP),
                exposure.dailyExposure(UUID.randomUUID(), LocalDate.of(2026, 12, 8)));
    }
}
