package com.paylink.paylink.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.application.AccountBlockManagementService;
import com.paylink.paylink.accounts.application.AccountLookupService;
import com.paylink.paylink.accounts.application.AccountRegistrationService;
import com.paylink.paylink.accounts.application.AccountCashTopUpService;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.api.AuthenticationUseCases.LoginResult;
import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionInvalidException;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionToken;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.BalanceView;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpResult;
import com.paylink.paylink.wallet.api.WalletPort.MovementHistoryPage;
import com.paylink.paylink.web.rest.AccountsController;
import com.paylink.paylink.web.rest.AuthController;
import com.paylink.paylink.web.rest.AgentCashTopUpController;
import com.paylink.paylink.web.rest.WalletController;
import com.paylink.paylink.web.api.RestExceptionHandler;
import com.paylink.paylink.web.security.ApiProblemWriter;
import com.paylink.paylink.web.security.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {AuthController.class, AccountsController.class,
        WalletController.class, AgentCashTopUpController.class})
@Import({SecurityConfiguration.class, ApiProblemWriter.class, RestExceptionHandler.class})
class SecurityRestApiTests {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final String TOKEN = "A".repeat(43);
    private static final AccountId CUSTOMER = new AccountId(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    private static final AccountId AGENT = new AccountId(UUID.fromString("22222222-2222-4222-8222-222222222222"));
    private static final UUID CUSTOMER_WALLET = UUID.fromString("33333333-3333-4333-8333-333333333333");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthenticationUseCases authentication;

    @MockitoBean
    private AccountRegistrationService registration;

    @MockitoBean
    private AccountLookupService lookup;

    @MockitoBean
    private AccountBlockManagementService blocks;

    @MockitoBean
    private AccountCashTopUpService cashTopUps;

    @MockitoBean
    private WalletPort wallet;

    @MockitoBean
    private Clock clock;

    @Test
    void protectedEndpointsRejectMissingAndMalformedBearerHeadersWithoutCreatingServletSessions() throws Exception {
        var unauthenticated = mvc.perform(get("/api/v1/wallet/balance"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(header().exists("X-Correlation-Id")).andReturn();
        assertNull(unauthenticated.getRequest().getSession(false));
        mvc.perform(get("/api/v1/wallet/balance").session(new org.springframework.mock.web.MockHttpSession()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer short"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer " + TOKEN,
                "Bearer " + TOKEN)).andExpect(status().isUnauthorized());
        verify(authentication, never()).validate(any(), any());
    }

    @Test
    void authenticationInfrastructureFailuresAreSanitized() throws Exception {
        when(authentication.validate(any(), any())).thenThrow(new IllegalStateException("database details"));
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "bEaReR   " + TOKEN))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("The request could not be completed."));
    }

    @Test
    void rejectsExpiredOrRevokedSessionAsUnauthorized() throws Exception {
        when(authentication.validate(any(), any())).thenThrow(new SessionInvalidException());
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void onlySuccessfulLoginReturnsOpaqueTokenAndSensitiveHeadersAreNoStore() throws Exception {
        var expires = Instant.parse("2026-12-17T18:00:00Z");
        when(authentication.login(any())).thenReturn(new LoginResult(new SessionToken(TOKEN), CUSTOMER,
                AccountRole.CUSTOMER, expires));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"+201000000001\",\"password\":\"secret\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.accessToken").value(TOKEN))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void invalidLoginIsGenericAndNotCached() throws Exception {
        when(authentication.login(any())).thenThrow(new AuthenticationFailedException());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"+201000000001\",\"password\":\"secret-value\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.detail").value("Invalid phone number or password."))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("secret-value"))));
    }

    @Test
    void registrationRejectsPrivilegedRoleAndUnknownFields() throws Exception {
        mvc.perform(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"A Customer\",\"phoneNumber\":\"01000000001\","
                        + "\"password\":\"secret\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(registration, never()).register(any());
    }

    @Test
    void currentPersistedActorControlsWalletOwnershipAndForgedHeadersAreIgnored() throws Exception {
        var current = actor(AccountRole.CUSTOMER);
        when(authentication.validate(any(), any())).thenReturn(current);
        when(wallet.balanceForActor(current)).thenReturn(new BalanceView(new WalletId(CUSTOMER_WALLET),
                money("32.50"), money("7.25")));
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer " + TOKEN)
                .header("X-Account-Id", AGENT.value()).header("X-Role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.available.amount").value("32.50"))
                .andExpect(jsonPath("$.held.amount").value("7.25"));
        verify(wallet).balanceForActor(current);
    }

    @Test
    void roleRestrictionsDenyAgentAccountLookupAndUnlistedInternalPaths() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(actor(AccountRole.AGENT));
        mvc.perform(get("/api/v1/accounts/" + CUSTOMER.value()).header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/internal/ledger/adjustments").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/not-listed").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        verify(lookup, never()).lookup(any(), any());
    }

    @Test
    void logoutRevokesOnlyThePresentedSession() throws Exception {
        var current = actor(AccountRole.CUSTOMER);
        when(authentication.validate(any(), any())).thenReturn(current);
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(authentication).logout(eq(new SessionToken(TOKEN)), any());
    }

    @Test
    void agentCashTopUpUsesTrustedAgentAndExactDecimalAmount() throws Exception {
        var current = actor(AccountRole.AGENT);
        var topUpId = UUID.fromString("44444444-4444-4444-8444-444444444444");
        when(authentication.validate(any(), any())).thenReturn(current);
        when(cashTopUps.transfer(any())).thenReturn(new CashTopUpResult(topUpId, new WalletId(CUSTOMER_WALLET),
                new WalletId(UUID.fromString("55555555-5555-4555-8555-555555555555")),
                new WalletPort.MovementRef(UUID.randomUUID()), false));
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + TOKEN)
                .header("Idempotency-Key", "cash-operation-01").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerAccountId\":\"66666666-6666-4666-8666-666666666666\","
                        + "\"amount\":\"125.40\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transferId").value(topUpId.toString()))
                .andExpect(jsonPath("$.amount.amount").value("125.40"));
        verify(cashTopUps).transfer(any());
    }

    @Test
    void nonAgentCannotUseAgentCashTopUp() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(actor(AccountRole.CUSTOMER));
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + TOKEN)
                .header("Idempotency-Key", "cash-operation-02").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerAccountId\":\"66666666-6666-4666-8666-666666666666\","
                        + "\"amount\":\"25.00\"}"))
                .andExpect(status().isForbidden());
        verify(cashTopUps, never()).transfer(any());
    }

    @Test
    void agentCashTopUpRejectsZeroAmountBeforeApplicationCall() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(actor(AccountRole.AGENT));
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + TOKEN)
                .header("Idempotency-Key", "cash-operation-zero").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerAccountId\":\"66666666-6666-4666-8666-666666666666\","
                        + "\"amount\":\"0.00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(cashTopUps, never()).transfer(any());
    }

    @Test
    void securityContextDoesNotLeakBetweenRequests() throws Exception {
        when(authentication.validate(any(), any())).thenReturn(actor(AccountRole.CUSTOMER));
        when(wallet.movementHistory(any(), any(), eq(25))).thenReturn(new MovementHistoryPage(java.util.List.of(),
                Optional.empty()));
        mvc.perform(get("/api/v1/wallet/movements?limit=25").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/wallet/movements?limit=25")).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedCorrelationIdIsRejectedAndReplacedInResponse() throws Exception {
        mvc.perform(get("/api/v1/wallet/balance").header("X-Correlation-Id", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(header().exists("X-Correlation-Id"));
    }

    private static Authenticated actor(AccountRole role) {
        AccountId accountId = role == AccountRole.AGENT ? AGENT : CUSTOMER;
        return new Authenticated(accountId, role,
                new CorrelationId(UUID.fromString("77777777-7777-4777-8777-777777777777")));
    }

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
