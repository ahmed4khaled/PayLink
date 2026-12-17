package com.paylink.paylink.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountEntity;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountRepository;
import com.paylink.paylink.wallet.infrastructure.WalletEntity;
import com.paylink.paylink.wallet.infrastructure.WalletRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real HTTP + PostgreSQL flows for the assembled Sama-owned security and REST boundary. */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class SecurityRestApiIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(9200);
    private static final CorrelationId CORRELATION = new CorrelationId(
            UUID.fromString("77777777-7777-4777-8777-777777777777"));
    private static final Pattern FIELD = Pattern.compile("\\\"%s\\\":\\\"([^\\\"]+)\\\"");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountCredentialRepository credentials;

    @Autowired
    private CredentialService credentialService;

    @Autowired
    private WalletRepository wallets;

    @Autowired
    private LedgerAccountRepository ledgerAccounts;

    @Autowired
    private WalletPort wallet;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void customerRegistrationLoginWalletReadAndLogoutWorkOverHttp() throws Exception {
        String phone = phone();
        var registration = mvc.perform(post("/api/v1/accounts").contentType("application/json")
                .content("{\"fullName\":\"HTTP Customer\",\"phoneNumber\":\"" + phone
                        + "\",\"password\":\"synthetic-password-123\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.verificationLevel").value("BASIC"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.walletId").doesNotExist())
                .andReturn();
        String accountId = field(registration, "accountId");

        var login = login(phone, "synthetic-password-123");
        String token = field(login, "accessToken");
        assertTrue(token.matches("^[A-Za-z0-9_-]{43}$"));
        mvc.perform(get("/api/v1/accounts/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(accountId))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available.amount").value("0.00"))
                .andExpect(jsonPath("$.held.amount").value("0.00"));
        mvc.perform(get("/api/v1/wallet/movements").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        mvc.perform(get("/api/v1/wallet/balance").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        assertEquals(1, jdbc.queryForObject("select count(*) from login_sessions where revoked_at is not null",
                Integer.class));
    }

    @Test
    void agentTransferAndSupportAdminEndpointsUsePersistedRolesAndExistingServices() throws Exception {
        AccountId customer = registerCustomer(phone());
        AccountId agent = provisionFixtureAccount(AccountRole.AGENT, phone(), "synthetic-agent-password");
        WalletId agentWallet = wallet(agent);
        seedAgentBalance(agent, agentWallet, "250.00");

        String agentToken = field(login(phoneFor(agent), "synthetic-agent-password"), "accessToken");
        String customerId = customer.value().toString();
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + agentToken)
                .header("Idempotency-Key", "agent-cash-http-01").contentType("application/json")
                .content("{\"customerAccountId\":\"" + customerId + "\",\"amount\":\"40.25\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount.amount").value("40.25"));
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + agentToken)
                .header("Idempotency-Key", "agent-cash-http-01").contentType("application/json")
                .content("{\"customerAccountId\":\"" + customerId + "\",\"amount\":\"40.25\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replay").value(true));
        assertEquals(new BigDecimal("209.75"), wallet.balanceForActor(
                new Authenticated(agent, AccountRole.AGENT, CORRELATION)).available().amount());
        assertEquals(new BigDecimal("40.25"), wallet.balanceForActor(
                new Authenticated(customer, AccountRole.CUSTOMER, CORRELATION)).available().amount());
        var firstAgentPage = mvc.perform(get("/api/v1/wallet/movements").param("limit", "1")
                .header("Authorization", "Bearer " + agentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty()).andReturn();
        var secondAgentPage = mvc.perform(get("/api/v1/wallet/movements")
                .param("cursor", field(firstAgentPage, "nextCursor")).param("limit", "1")
                .header("Authorization", "Bearer " + agentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andReturn();
        assertNotEquals(field(firstAgentPage, "movementId"), field(secondAgentPage, "movementId"));
        String customerToken = field(login(phoneFor(customer), "synthetic-customer-password"), "accessToken");
        mvc.perform(get("/api/v1/wallet/movements").header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].availableChange.amount").value("40.25"));
        mvc.perform(post("/api/v1/agents/cash-top-ups").header("Authorization", "Bearer " + agentToken)
                .header("Idempotency-Key", "agent-cash-http-insufficient").contentType("application/json")
                .content("{\"customerAccountId\":\"" + customerId + "\",\"amount\":\"9999.00\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        AccountId support = provisionFixtureAccount(AccountRole.SUPPORT, phone(), "synthetic-support-password");
        String supportToken = field(login(phoneFor(support), "synthetic-support-password"), "accessToken");
        var block = mvc.perform(post("/api/v1/accounts/" + customerId + "/blocks").header("Authorization",
                "Bearer " + supportToken).contentType("application/json")
                .content("{\"reasonCode\":\"CASE_REVIEW\",\"sourceReference\":\"CASE-HTTP-01\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("MANUAL")).andReturn();
        String blockId = field(block, "blockId");
        mvc.perform(get("/api/v1/accounts/" + customerId + "/blocks")
                .header("Authorization", "Bearer " + supportToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sourceReference").value("CASE-HTTP-01"));
        mvc.perform(post("/api/v1/accounts/" + customerId + "/blocks/" + blockId + "/lift")
                .header("Authorization", "Bearer " + supportToken).contentType("application/json")
                .content("{\"reasonCode\":\"CASE_CLEARED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.liftReasonCode").value("CASE_CLEARED"));

        AccountId admin = provisionFixtureAccount(AccountRole.ADMIN, phone(), "synthetic-admin-password");
        String adminToken = field(login(phoneFor(admin), "synthetic-admin-password"), "accessToken");
        mvc.perform(get("/api/v1/accounts/" + customerId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(customerId))
                .andExpect(jsonPath("$.verificationLevel").value("BASIC"));
        mvc.perform(get("/api/v1/accounts/" + customerId).header("Authorization", "Bearer " + agentToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateRegistrationAndInvalidCredentialsHaveSafeHttpResponses() throws Exception {
        String phone = phone();
        mvc.perform(post("/api/v1/accounts").contentType("application/json")
                .content("{\"fullName\":\"Duplicate Check\",\"phoneNumber\":\"" + phone
                        + "\",\"password\":\"synthetic-password-123\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/accounts").contentType("application/json")
                .content("{\"fullName\":\"Duplicate Check\",\"phoneNumber\":\"" + phone
                        + "\",\"password\":\"synthetic-password-123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_ACCOUNT"));
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"phoneNumber\":\"" + phone + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.detail").value("Invalid phone number or password."));
    }

    private AccountId registerCustomer(String phone) throws Exception {
        var result = mvc.perform(post("/api/v1/accounts").contentType("application/json")
                .content("{\"fullName\":\"Target Customer\",\"phoneNumber\":\"" + phone
                        + "\",\"password\":\"synthetic-customer-password\"}"))
                .andExpect(status().isCreated()).andReturn();
        return new AccountId(UUID.fromString(field(result, "accountId")));
    }

    private AccountId provisionFixtureAccount(AccountRole role, String phone, String password) {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, phone, "Fixture " + role, role,
                VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(accountId, credentialService.hash(password)));
        return accountId;
    }

    private WalletId wallet(AccountId owner) {
        var id = UUID.randomUUID();
        wallets.saveAndFlush(new WalletEntity(id, owner.value()));
        ledgerAccounts.saveAllAndFlush(List.of(
                new LedgerAccountEntity(UUID.randomUUID(), id, LedgerAccountEntity.Kind.AVAILABLE),
                new LedgerAccountEntity(UUID.randomUUID(), id, LedgerAccountEntity.Kind.HELD)));
        return new WalletId(id);
    }

    private void seedAgentBalance(AccountId agent, WalletId walletId, String amount) {
        wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(agent, walletId,
                new Money(new BigDecimal(amount), EGP), "synthetic-agent-funding-" + agent.value(),
                new Authenticated(agent, AccountRole.CUSTOMER, CORRELATION)));
    }

    private MvcResult login(String phone, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"phoneNumber\":\"" + phone + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
    }

    private String phoneFor(AccountId accountId) {
        return accounts.findById(accountId.value()).orElseThrow().normalizedPhone();
    }

    private static String phone() {
        return "+20100000" + PHONE_SUFFIX.incrementAndGet();
    }

    private static String field(MvcResult result, String field) throws Exception {
        var matcher = Pattern.compile(FIELD.pattern().formatted(Pattern.quote(field)))
                .matcher(result.getResponse().getContentAsString());
        assertTrue(matcher.find(), "missing JSON field " + field);
        return matcher.group(1);
    }
}
