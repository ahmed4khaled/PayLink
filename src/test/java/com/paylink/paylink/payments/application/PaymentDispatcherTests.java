package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.domain.PaymentDispatchTransactions;
import com.paylink.paylink.payments.domain.PaymentOutcomeProcessor;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class PaymentDispatcherTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private final PaymentDispatchTransactions dispatches = mock(PaymentDispatchTransactions.class);
    private final PaymentOutcomeProcessor outcomes = mock(PaymentOutcomeProcessor.class);
    private final BillerAdapter adapter = mock(BillerAdapter.class);
    private final PaymentUseCases.PaymentReference reference = new PaymentUseCases.PaymentReference("PAY-"
            + UUID.randomUUID());
    private final ProviderCorrelation providerCorrelation = new ProviderCorrelation(reference.value());
    private final ActorContext.Authenticated actor = new ActorContext.Authenticated(new AccountId(UUID.randomUUID()),
            AccountRole.CUSTOMER, new CorrelationId(UUID.randomUUID()));
    private final PaymentUseCases.PaymentView view = new PaymentUseCases.PaymentView(reference,
            PaymentUseCases.PaymentState.SENT_TO_BILLER, money("10.00"), money("1.00"), money("11.00"),
            Optional.empty(), Optional.empty());

    @AfterEach
    void clearTransactionMarker() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void providerSubmissionRunsOnlyAfterTheCommittedDispatchClaimReturns() {
        var request = new BillerRequest(providerCorrelation, "POWER", java.util.Map.of("meter", "123"),
                money("10.00"), new ProviderEvidence("quote-evidence"));
        var submission = new PaymentDispatchTransactions.Submission(new PaymentId(UUID.randomUUID()),
                reference, "ElectroCo", request, view);
        when(dispatches.claim(reference, actor)).thenReturn(Optional.of(submission));
        when(adapter.code()).thenReturn("ElectroCo");
        when(adapter.submit(request)).thenAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return new BillerResult(providerCorrelation, ResultKind.UNCERTAIN, Optional.empty(),
                    "submission-timeout", Optional.empty());
        });
        var router = new BillerAdapterRouter(List.of(adapter));
        when(outcomes.apply(any())).thenReturn(new PaymentUseCases.OutcomeResult(
                PaymentUseCases.OutcomeDisposition.APPLIED, view));
        var dispatcher = new PaymentDispatcher(dispatches, outcomes, router, Clock.systemUTC());

        dispatcher.dispatch(reference, actor);

        verify(adapter).submit(request);
        verify(outcomes).apply(any());
    }

    @Test
    void dispatcherRefusesProviderHttpWhenCalledFromAnActiveTransaction() {
        var request = new BillerRequest(providerCorrelation, "POWER", java.util.Map.of("meter", "123"),
                money("10.00"), new ProviderEvidence("quote-evidence"));
        when(dispatches.claim(reference, actor)).thenReturn(Optional.of(new PaymentDispatchTransactions.Submission(
                new PaymentId(UUID.randomUUID()), reference, "ElectroCo", request, view)));
        when(adapter.code()).thenReturn("ElectroCo");
        var dispatcher = new PaymentDispatcher(dispatches, outcomes,
                new BillerAdapterRouter(List.of(adapter)), Clock.systemUTC());

        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(IllegalStateException.class, () -> dispatcher.dispatch(reference, actor));

        verify(adapter, never()).submit(any());
        verifyNoInteractions(outcomes);
    }

    private static Money money(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
