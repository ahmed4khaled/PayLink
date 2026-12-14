package com.paylink.paylink.payments.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;

class PaymentOutcomeEventMapperTest {
    @Test
    void onlyCommittedAuthoritativeSuccessAndReleasedFailureMapToEvents() {
        for (var state : PaymentState.values()) {
            var payment = new PaymentView(new PaymentReference("PAY-123"), state, money("100.00"),
                    money("2.50"), money("102.50"), Optional.empty(), Optional.empty());
            var mapped = PaymentOutcomeEventMapper.fromCommittedPayment(payment, paymentId(), accountId(),
                    Instant.EPOCH, correlation());
            if (state == PaymentState.COMPLETED) {
                assertThat(mapped).isPresent();
                assertThat(mapped.orElseThrow().outcome()).isEqualTo(PaymentOutcomeEvent.Outcome.SUCCESS);
            } else if (state == PaymentState.REFUNDED) {
                assertThat(mapped).isPresent();
                assertThat(mapped.orElseThrow().outcome()).isEqualTo(PaymentOutcomeEvent.Outcome.FAILURE);
            } else {
                assertThat(mapped).isEmpty();
            }
        }
    }

    @Test
    void repeatedPaymentOutcomeHasStableLogicalIdentity() {
        var payment = new PaymentView(new PaymentReference("PAY-123"), PaymentState.REFUNDED,
                money("100.00"), money("2.50"), money("102.50"), Optional.empty(), Optional.empty());
        var first = PaymentOutcomeEventMapper.fromCommittedPayment(payment, paymentId(), accountId(),
                Instant.EPOCH, correlation()).orElseThrow();
        var replay = PaymentOutcomeEventMapper.fromCommittedPayment(payment, first.paymentId(), accountId(),
                Instant.EPOCH, correlation()).orElseThrow();
        assertThat(replay.eventId()).isEqualTo(first.eventId());
        assertThat(replay.outcome()).isEqualTo(first.outcome());
    }

    @Test
    void eventRequiresPositiveEgpWithinDatabasePrecision() {
        assertThatThrownBy(() -> new PaymentOutcomeEvent(UUID.randomUUID(), paymentId(),
                new PaymentReference("PAY-123"), accountId(), PaymentOutcomeEvent.Outcome.SUCCESS,
                money("10000000000000000.00"), Optional.empty(), Instant.EPOCH, correlation()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Money money(String value) {
        return new Money(new BigDecimal(value), Currency.getInstance("EGP"));
    }

    private static PaymentId paymentId() { return new PaymentId(UUID.randomUUID()); }
    private static AccountId accountId() { return new AccountId(UUID.randomUUID()); }
    private static CorrelationId correlation() { return new CorrelationId(UUID.randomUUID()); }
}
