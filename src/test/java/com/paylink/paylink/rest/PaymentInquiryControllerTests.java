package com.paylink.paylink.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.catalog.api.CatalogPort.InvalidSubscriberFieldsException;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryProblem;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.payments.api.PaymentUseCases;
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

@WebMvcTest(PaymentInquiryController.class)
@Import({com.paylink.paylink.web.security.SecurityConfiguration.class,
        com.paylink.paylink.web.api.RestExceptionHandler.class,
        com.paylink.paylink.web.security.ApiProblemWriter.class})
class PaymentInquiryControllerTests {
    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyzABCDEFG1234567890";
    private static final UUID ACCOUNT_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID SERVICE_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID QUOTE_ID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
    private static final UUID CORRELATION_ID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthenticationUseCases authentication;

    @MockitoBean
    private PaymentUseCases inquiries;

    @Test
    void createsQuoteAndPropagatesAuthenticatedActorAndCorrelation() throws Exception {
        var actor = customer();
        when(authentication.validate(any(), any())).thenReturn(actor);
        when(inquiries.inquire(any(), any())).thenReturn(new OfferedQuote(new QuoteId(QUOTE_ID),
                new ServiceId(SERVICE_ID), money("350"), money("2.5"), money("352.5"),
                Instant.parse("2026-12-17T02:00:00Z")));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN)
                .header("X-Correlation-Id", CORRELATION_ID))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Correlation-Id", CORRELATION_ID.toString()))
                .andExpect(jsonPath("$.quoteId").value(QUOTE_ID.toString()))
                .andExpect(jsonPath("$.principal.amount").value("350.00"))
                .andExpect(jsonPath("$.fee.amount").value("2.50"))
                .andExpect(jsonPath("$.total.amount").value("352.50"));

        verify(inquiries).inquire(any(InquiryCommand.class), org.mockito.ArgumentMatchers.eq(actor));
        verify(authentication).validate(any(), org.mockito.ArgumentMatchers.eq(new CorrelationId(CORRELATION_ID)));
        assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void returnsProviderRefusalAs422DomainResponse() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(inquiries.inquire(any(), any())).thenReturn(new InquiryProblem(InquiryFailure.REFUSED, "bill-not-payable"));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.failure").value("REFUSED"))
                .andExpect(jsonPath("$.reasonCode").value("bill-not-payable"));
    }

    @Test
    void rejectsMissingAndInvalidBearerCredentialsWithProblemDetails() throws Exception {
        mvc.perform(inquiryRequest())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"PayLink\""))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer malformed token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));

        when(authentication.validate(any(), any())).thenThrow(new AuthenticationUseCases.SessionInvalidException());
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));

        mvc.perform(inquiryRequest().header("Authorization", "Basic " + TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sanitizesUnexpectedSessionValidationFailures() throws Exception {
        when(authentication.validate(any(), any())).thenThrow(new IllegalStateException("database details"));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("The request could not be completed."));
    }

    @Test
    void deniesDisallowedRoleBeforeCallingInquiryService() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(new ActorContext.Authenticated(
                new AccountId(ACCOUNT_ID), AccountRole.ADMIN, new CorrelationId(CORRELATION_ID)));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verify(inquiries, never()).inquire(any(), any());
        when(authentication.validate(any(), any())).thenReturn(new ActorContext.Authenticated(
                new AccountId(ACCOUNT_ID), AccountRole.SUPPORT, new CorrelationId(CORRELATION_ID)));
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
    }

    @Test
    void permitsAgentAndPassesPersistedActorToInquiry() throws Exception {
        var agent = new ActorContext.Authenticated(new AccountId(ACCOUNT_ID), AccountRole.AGENT,
                new CorrelationId(CORRELATION_ID));
        when(authentication.validate(any(), any())).thenReturn(agent);
        when(inquiries.inquire(any(), any())).thenReturn(new InquiryProblem(InquiryFailure.UNAVAILABLE,
                "provider-unavailable"));
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isServiceUnavailable());
        verify(inquiries).inquire(any(), org.mockito.ArgumentMatchers.eq(agent));
    }

    @Test
    void acceptsCaseInsensitiveBearerSchemeAndRejectsAmbiguousAuthorizationHeaders() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(inquiries.inquire(any(), any())).thenReturn(new InquiryProblem(InquiryFailure.UNAVAILABLE,
                "provider-unavailable"));
        mvc.perform(inquiryRequest().header("Authorization", "bEaReR   " + TOKEN))
                .andExpect(status().isServiceUnavailable());
        verify(authentication).validate(any(), any());

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN, "Basic " + TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN, "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized());
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN + ",Bearer " + TOKEN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void mapsEveryPaymentFailureToItsDocumentedStatusAndCode() throws Exception {
        var cases = new Object[][] {{Error.FORBIDDEN, 403}, {Error.ACCOUNT_BLOCKED, 403}, {Error.NOT_FOUND, 404},
                {Error.IDEMPOTENCY_CONFLICT, 409}, {Error.RECONFIRMATION_REQUIRED, 409},
                {Error.PAYER_WALLET_MISSING, 409}, {Error.QUOTE_EXPIRED, 410}};
        when(authentication.validate(any(), any())).thenReturn(customer());
        for (var testCase : cases) {
            var error = (Error) testCase[0];
            doThrow(new com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure(error))
                    .when(inquiries).inquire(any(), any());
            mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                    .andExpect(status().is((int) testCase[1]))
                    .andExpect(jsonPath("$.code").value(error.name()))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(error.name()))));
        }
    }

    @Test
    void generatesCorrelationAndRejectsNilOrMalformedCorrelationIds() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        when(inquiries.inquire(any(), any())).thenReturn(new InquiryProblem(InquiryFailure.UNAVAILABLE,
                "provider-unavailable"));

        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("X-Correlation-Id"));
        mvc.perform(inquiryRequest().header("X-Correlation-Id", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists("X-Correlation-Id"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(inquiryRequest().header("X-Correlation-Id", "bad"))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists("X-Correlation-Id"));
        mvc.perform(inquiryRequest().header("X-Correlation-Id",
                CORRELATION_ID.toString(), CORRELATION_ID.toString())
                .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists("X-Correlation-Id"));
        mvc.perform(inquiryRequest().header("X-Correlation-Id",
                CORRELATION_ID + "," + CORRELATION_ID).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsMalformedJsonUnknownFieldsAndInvalidServiceIds() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        mvc.perform(post("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceId\":\"" + SERVICE_ID
                        + "\",\"subscriberFields\":{\"meterNumber\":\"123\"}} {}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceId\":\"" + SERVICE_ID
                        + "\",\"subscriberFields\":{\"meterNumber\":\"123\"},\"payerId\":\"spoofed\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceId\":\"00000000-0000-0000-0000-000000000000\","
                        + "\"subscriberFields\":{\"meterNumber\":\"123\"}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceId\":\"" + SERVICE_ID
                        + "\",\"subscriberFields\":{\"meterNumber\":\" \"}}"))
                .andExpect(status().isBadRequest());
        for (var body : new String[] {
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":123}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":true}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":null}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"bad key\":\"1\"}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"" + "a".repeat(65) + "\":\"1\"}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":\"" + "x".repeat(129) + "\"}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"a\":\"1\",\"b\":\"1\",\"c\":\"1\",\"d\":\"1\",\"e\":\"1\",\"f\":\"1\",\"g\":\"1\",\"h\":\"1\",\"i\":\"1\",\"j\":\"1\",\"k\":\"1\",\"l\":\"1\",\"m\":\"1\",\"n\":\"1\",\"o\":\"1\",\"p\":\"1\",\"q\":\"1\"}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":\"1\"}}",
                "{\"serviceId\":\"" + SERVICE_ID + "\",\"subscriberFields\":{\"meterNumber\":\"1\",\"meterNumber\":\"2\"}}",
                "{\"serviceId\":\"not-a-uuid\",\"subscriberFields\":{\"meterNumber\":\"1\"}}"}) {
            mvc.perform(post("/api/v1/payments/inquiries").header("Authorization", "Bearer " + TOKEN)
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void onlyTypedSubscriberValidationIsClassifiedAsBadRequest() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        doThrow(new InvalidSubscriberFieldsException("unsafe internal detail"))
                .when(inquiries).inquire(any(), any());
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("One or more request values are invalid."));

        doThrow(new IllegalArgumentException("internal programming failure"))
                .when(inquiries).inquire(any(), any());
        mvc.perform(inquiryRequest().header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("The request could not be completed."));
    }

    @Test
    void preservesSpringHttpSemanticsForMethodMediaAndMissingRoute() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(customer());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/payments/inquiries")
                .header("Authorization", "Bearer " + TOKEN)).andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", org.hamcrest.Matchers.containsString("POST")));
        mvc.perform(post("/api/v1/payments/inquiries").header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.TEXT_PLAIN).content("hello")).andExpect(status().isUnsupportedMediaType());
        mvc.perform(get("/this-route-does-not-exist").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        when(authentication.validate(any(), any())).thenReturn(customer());
        mvc.perform(get("/api/v1/future-business-operation").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder inquiryRequest() {
        return post("/api/v1/payments/inquiries").contentType(MediaType.APPLICATION_JSON)
                .content("{\"serviceId\":\"" + SERVICE_ID
                        + "\",\"subscriberFields\":{\"meterNumber\":\"1234567890\"}}");
    }

    private static ActorContext.Authenticated customer() {
        return new ActorContext.Authenticated(new AccountId(ACCOUNT_ID), AccountRole.CUSTOMER,
                new CorrelationId(CORRELATION_ID));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), java.util.Currency.getInstance("EGP"));
    }
}
