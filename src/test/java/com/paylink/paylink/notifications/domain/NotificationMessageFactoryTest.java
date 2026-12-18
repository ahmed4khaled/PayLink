package com.paylink.paylink.notifications.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.paylink.paylink.payments.api.PaymentOutcomeEvent;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;

class NotificationMessageFactoryTest {
    private final NotificationMessageFactory messages = new NotificationMessageFactory();

    @Test
    void createsCustomerSafeSuccessMessageFromConfirmedAmounts() {
        var message = messages.create(notice(PaymentOutcomeEvent.Outcome.SUCCESS, "confirmed"));

        assertThat(message).isEqualTo("""
                Your PayLink payment was successful.
                Reference: PAY-123456
                Total: EGP 102.50""");
    }

    @Test
    void createsFailureMessageWithoutClaimingRefundOrExposingInternalCode() {
        var message = messages.create(notice(PaymentOutcomeEvent.Outcome.FAILURE, "PROVIDER_SECRET"));

        assertThat(message).isEqualTo("""
                Your PayLink payment could not be completed.
                Reference: PAY-123456""");
        assertThat(message).doesNotContain("PROVIDER_SECRET", "refund", "exception");
    }

    @Test
    void includesOnlyAnAllowListedCustomerSafeFailureReason() {
        var message = messages.create(notice(PaymentOutcomeEvent.Outcome.FAILURE, "meter-not-found"));

        assertThat(message).contains("Reason: The billing reference could not be found.");
        assertThat(message).doesNotContain("meter-not-found");
    }

    @Test
    void explainsAquacoOverBillRefusalWithoutEchoingProviderText() {
        var message = messages.create(notice(PaymentOutcomeEvent.Outcome.FAILURE, "BILL_AMOUNT_EXCEEDED"));

        assertThat(message).contains("Reason: The payment amount exceeds the current bill amount.");
        assertThat(message).doesNotContain("BILL_AMOUNT_EXCEEDED", "amount-exceeds-bill");
    }

    private static PaymentOutcomeEvent notice(PaymentOutcomeEvent.Outcome outcome, String resultCode) {
        return new PaymentOutcomeEvent(UUID.randomUUID(),
                new PaymentId(UUID.randomUUID()),
                new PaymentReference("PAY-123456"),
                new AccountId(UUID.randomUUID()),
                outcome,
                new Money(new BigDecimal("102.50"), Currency.getInstance("EGP")),
                Optional.of(resultCode),
                Instant.parse("2026-12-14T10:00:00Z"),
                new CorrelationId(UUID.randomUUID()));
    }
}
