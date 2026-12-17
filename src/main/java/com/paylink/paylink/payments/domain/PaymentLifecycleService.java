package com.paylink.paylink.payments.domain;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.application.PaymentDispatcher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Application entry point for admission followed by one guarded provider dispatch. */
@Service
public class PaymentLifecycleService {
    private final PaymentAdmissionService admission;
    private final PaymentDispatcher dispatcher;

    PaymentLifecycleService(PaymentAdmissionService admission, PaymentDispatcher dispatcher) {
        this.admission = admission;
        this.dispatcher = dispatcher;
    }

    public PaymentUseCases.PayResult pay(PaymentUseCases.PayCommand command, ActorContext actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Payment admission cannot run in a database transaction");
        }
        var admitted = admission.admit(command, actor);
        if (admitted.disposition() == PaymentUseCases.PayDisposition.REPLAYED
                || admitted.payment().state() != PaymentUseCases.PaymentState.FUNDS_HELD) {
            return admitted;
        }
        var outcome = dispatcher.dispatch(admitted.payment().reference(), actor);
        return new PaymentUseCases.PayResult(outcome, admitted.disposition());
    }
}
