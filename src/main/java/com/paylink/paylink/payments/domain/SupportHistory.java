package com.paylink.paylink.payments.domain;

import java.time.Instant;
import java.util.List;

import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupportHistory {
    private final PaymentRepository payments;
    private final PaymentStatusHistoryRepository history;

    SupportHistory(PaymentRepository payments, PaymentStatusHistoryRepository history) {
        this.payments = payments;
        this.history = history;
    }

    @Transactional(readOnly = true)
    public List<Transition> find(PaymentReference reference, Authenticated actor) {
        if (actor.role() != AccountRole.SUPPORT) {
            throw new PaymentFailure(Error.FORBIDDEN);
        }
        var payment = payments.findByPublicReference(reference.value())
                .orElseThrow(() -> new PaymentFailure(Error.NOT_FOUND));
        return history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id()).stream()
                .map(row -> new Transition(row.id().sequenceNo(), row.toStatus().name(), row.reasonCode(),
                        row.occurredAt())).toList();
    }

    public record Transition(int sequence, String state, String reasonCode, Instant occurredAt) { }
}
