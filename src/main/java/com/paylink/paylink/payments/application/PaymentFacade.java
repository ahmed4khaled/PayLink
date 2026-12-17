package com.paylink.paylink.payments.application;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence;
import com.paylink.paylink.payments.api.PaymentUseCases.OutcomeResult;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteView;
import com.paylink.paylink.payments.domain.PaymentLifecycleService;
import com.paylink.paylink.payments.domain.PaymentLookupService;
import com.paylink.paylink.payments.domain.PaymentOutcomeProcessor;
import org.springframework.stereotype.Service;

/** Public application boundary that delegates each payment use case to its owning service. */
@Service
public class PaymentFacade implements PaymentUseCases {
    private final PaymentInquiryService inquiries;
    private final PaymentLifecycleService lifecycle;
    private final PaymentLookupService lookups;
    private final PaymentOutcomeProcessor outcomes;

    public PaymentFacade(PaymentInquiryService inquiries, PaymentLifecycleService lifecycle,
            PaymentLookupService lookups, PaymentOutcomeProcessor outcomes) {
        this.inquiries = inquiries;
        this.lifecycle = lifecycle;
        this.lookups = lookups;
        this.outcomes = outcomes;
    }

    @Override
    public QuoteView inquire(InquiryCommand command, ActorContext actor) {
        return inquiries.inquire(command, actor);
    }

    @Override
    public PayResult pay(PayCommand command, ActorContext actor) {
        return lifecycle.pay(command, actor);
    }

    @Override
    public PaymentView get(PaymentReference reference, ActorContext actor) {
        return lookups.get(reference, actor);
    }

    @Override
    public OutcomeResult applyOutcome(OutcomeEvidence evidence) {
        return outcomes.apply(evidence);
    }
}
