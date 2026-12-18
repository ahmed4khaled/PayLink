package com.paylink.paylink.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.PayDisposition;
import com.paylink.paylink.payments.api.PaymentUseCases.PayResult;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PaymentController.class)
@Import({com.paylink.paylink.web.security.SecurityConfiguration.class,
        com.paylink.paylink.web.api.RestExceptionHandler.class,
        com.paylink.paylink.web.security.ApiProblemWriter.class})
class PaymentControllerTests {
    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyzABCDEFG1234567890";
    private static final UUID ACCOUNT_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID QUOTE_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID CORRELATION_ID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");
    private static final String REFERENCE = "PAY-20261217-000001";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthenticationUseCases authentication;

    @MockitoBean
    private PaymentUseCases payments;

    @Test
    void mapsCreatedAndReplayDispositionToStatusLocationAndCurrentView() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(payments.pay(any(), any())).thenReturn(
                new PayResult(view(PaymentState.COMPLETED, null, "receipt-001"), PayDisposition.CREATED),
                new PayResult(view(PaymentState.COMPLETED, null, "receipt-001"), PayDisposition.REPLAYED));

        mvc.perform(payRequest())
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/payments/" + REFERENCE))
                .andExpect(header().string("X-Correlation-Id", CORRELATION_ID.toString()))
                .andExpect(jsonPath("$.reference").value(REFERENCE))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.principal.amount").value("97.50"))
                .andExpect(jsonPath("$.fee.amount").value("2.50"))
                .andExpect(jsonPath("$.total.amount").value("100.00"))
                .andExpect(jsonPath("$.receiptReference").value("receipt-001"));

        mvc.perform(payRequest())
                .andExpect(status().isOk())
                .andExpect(header().string("Location", "/api/v1/payments/" + REFERENCE))
                .andExpect(jsonPath("$.reference").value(REFERENCE));
        verify(payments, org.mockito.Mockito.times(2)).pay(any(), org.mockito.ArgumentMatchers.eq(customer()));
    }

    @Test
    void returnsPersistedRejectedAndUnknownStatesAsPaymentViewsWithoutReceipts() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(payments.pay(any(), any())).thenReturn(
                new PayResult(view(PaymentState.REJECTED, "INSUFFICIENT_FUNDS", null), PayDisposition.CREATED),
                new PayResult(view(PaymentState.UNKNOWN, "BILLER_TIMEOUT", null), PayDisposition.CREATED));

        mvc.perform(payRequest())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("REJECTED"))
                .andExpect(jsonPath("$.resultCode").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.receiptReference").doesNotExist());
        mvc.perform(payRequest())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("UNKNOWN"))
                .andExpect(jsonPath("$.resultCode").value("BILLER_TIMEOUT"))
                .andExpect(jsonPath("$.receiptReference").doesNotExist());
    }

    @Test
    void paymentRequestRejectsUnknownDuplicateTrailingAndMalformedFieldsBeforeUseCase() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        for (var json : new String[] {
                "{\"quoteId\":\"" + QUOTE_ID + "\",\"idempotencyKey\":\"key-1\",\"payerId\":\"spoof\"}",
                "{\"quoteId\":\"" + QUOTE_ID + "\",\"quoteId\":\"" + QUOTE_ID
                        + "\",\"idempotencyKey\":\"key-1\"}",
                "{\"quoteId\":\"" + QUOTE_ID + "\",\"idempotencyKey\":\"key-1\"} {}",
                "{\"quoteId\":\"00000000-0000-0000-0000-000000000000\",\"idempotencyKey\":\"key-1\"}",
                "{\"quoteId\":\"" + QUOTE_ID + "\",\"idempotencyKey\":\"\"}",
                "{\"quoteId\":\"" + QUOTE_ID + "\",\"idempotencyKey\":\"key-1\","
                        + "\"amount\":100,\"fee\":1,\"total\":101,\"state\":\"COMPLETED\"}"}) {
            mvc.perform(payRequest().content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verify(payments, never()).pay(any(), any());
    }

    @Test
    void malformedPaymentReferenceIsBadRequestAndDoesNotReachLookup() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        mvc.perform(get("/api/v1/payments/invalid!reference").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(payments, never()).get(any(), any());
    }

    @Test
    void getsOwnerScopedPersistedPaymentThroughPublicUseCase() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(payments.get(new PaymentReference(REFERENCE), customer()))
                .thenReturn(view(PaymentState.COMPLETED, null, "receipt-001"));

        mvc.perform(get("/api/v1/payments/" + REFERENCE)
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-Correlation-Id", CORRELATION_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", CORRELATION_ID.toString()))
                .andExpect(jsonPath("$.reference").value(REFERENCE))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.receiptReference").value("receipt-001"));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder payRequest() {
        return post("/api/v1/payments")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-Correlation-Id", CORRELATION_ID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"quoteId\":\"" + QUOTE_ID + "\",\"idempotencyKey\":\"key-1\"}");
    }

    private static ActorContext.Authenticated customer() {
        return new ActorContext.Authenticated(new AccountId(ACCOUNT_ID), AccountRole.CUSTOMER,
                new CorrelationId(CORRELATION_ID));
    }

    private static PaymentView view(PaymentState state, String result, String receipt) {
        return new PaymentView(new PaymentReference(REFERENCE), state, money("97.50"), money("2.50"),
                money("100.00"), Optional.ofNullable(result), Optional.ofNullable(receipt));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }
}
