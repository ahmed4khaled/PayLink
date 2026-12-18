package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import org.testcontainers.utility.MountableFile;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.GenericContainer;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.Mac;
import java.util.HexFormat;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.application.AccountRegistrationService;
import com.paylink.paylink.accounts.application.RegistrationCommand;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.payments.application.PaymentRecoveryWorker;
import com.paylink.paylink.notifications.application.NotificationService;
import com.paylink.paylink.notifications.api.NotificationChannel;
import com.paylink.paylink.notifications.configuration.NotificationsProperties;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** PostgreSQL-backed HTTP payment journey using the production facade and a deterministic provider server. */
@Testcontainers
@org.springframework.test.context.ActiveProfiles("provider-mocks")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {"paylink.payment.recovery.enabled=true",
        "paylink.payment.recovery.poll-interval-millis=3600000",
        "paylink.notifications.dispatch-enabled=false", "electroco.v1.payment-timeout=PT0.3S",
        "electroco.v1.status-timeout=PT1S"})
@AutoConfigureMockMvc
class PaymentRestJourneyIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(7000);
    private static final AtomicInteger INQUIRIES = new AtomicInteger();
    private static final AtomicInteger SUBMISSIONS = new AtomicInteger();
    private static final AtomicReference<String> NEXT_PAYMENT_OUTCOME = new AtomicReference<>("CONFIRMED");
    private static final AtomicReference<String> DELAY_METER = new AtomicReference<>("");
    private static final Map<String, String> PROVIDER_RESULTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID CORRELATION = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd");
    private static HttpServer provider;

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private MockMvc mvc;
    @Autowired private AccountRegistrationService registration;
    @Autowired private AuthenticationUseCases authentication;
    @Autowired private WalletPort wallet;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PaymentRecoveryWorker recoveryWorker;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationsProperties notificationProperties;

    private static final String CALLBACK_SECRET = UUID.randomUUID().toString();
    private static final String PATH = "/api/v1/callbacks/topupnet";
    private static final String TIMESTAMP = "X-PayLink-Mock-Timestamp";
    private static final String DELIVERY = "X-PayLink-Mock-Delivery-Id";
    private static final String SIGNATURE = "X-PayLink-Mock-Signature";

    @Container
    static final GenericContainer<?> WATER = mock("aquaco", 8082);
    @Container
    static final GenericContainer<?> MOBILE = mock("topupnet", 8083)
            .withEnv("TOPUPNET_MOCK_CALLBACK_SECRET", CALLBACK_SECRET)
            .withEnv("TOPUPNET_CALLBACK_DELAY_SECONDS", "0")
            .withEnv("TOPUPNET_MOCK_PRINCIPAL", "100.00");

    private static GenericContainer<?> mock(String name, int port) {
        return new GenericContainer<>("python:3.13-slim")
                .withCopyFileToContainer(MountableFile.forHostPath("mocks/mock_support.py"), "/app/mock_support.py")
                .withCopyFileToContainer(MountableFile.forHostPath("mocks/" + name + "-v1/server.py"),
                        "/app/mock/server.py")
                .withCopyFileToContainer(MountableFile.forHostPath("src/test/resources/provider_journey_fixture.py"),
                        "/app/mock/fixture.py")
                .withCommand("python", "/app/mock/fixture.py", name)
                .withExposedPorts(port).waitingFor(Wait.forHttp("/health"));
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ensureProvider();
        registry.add("aquaco.payment-timeout", () -> "PT4S");
        registry.add("aquaco.base-url", () -> "http://" + WATER.getHost() + ":" + WATER.getFirstMappedPort());
        registry.add("topupnet.base-url", () -> "http://" + MOBILE.getHost() + ":" + MOBILE.getFirstMappedPort());
        registry.add("topupnet.mock-callback-secret", () -> CALLBACK_SECRET);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("electroco.v1.base-url", () -> "http://localhost:" + provider.getAddress().getPort());
    }

    @BeforeEach
    void resetProviderCounters() {
        jdbc.update("UPDATE payment_limit_configuration SET basic_daily_limit = 30000.00, "
                + "single_maximum = 5000.00 WHERE configuration_id = 1");
        INQUIRIES.set(0);
        SUBMISSIONS.set(0);
        NEXT_PAYMENT_OUTCOME.set("CONFIRMED");
        DELAY_METER.set("");
        PROVIDER_RESULTS.clear();
    }

    @AfterAll
    static void stopProvider() {
        if (provider != null) {
            provider.stop(0);
        }
    }

    @Test
    void inquiryCreateReplayAndOwnerLookupUsePersistedProductionPaymentServices() throws Exception {
        var phone = "0100123" + String.format("%04d", PHONE_SUFFIX.incrementAndGet());
        var password = "REST journey password";
        AccountView owner = registration.register(new RegistrationCommand("REST Journey Customer", phone, password));
        var ownerWallet = owner.personalWalletId().orElseThrow();
        var ownerSession = authentication.login(new AuthenticationUseCases.LoginCommand(phone, password,
                new CorrelationId(CORRELATION)));
        seedFunds(ownerWallet.value(), "200.00");
        var serviceId = createService();

        var inquiry = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/payments/inquiries")
                        .header("Authorization", "Bearer " + ownerSession.token().value())
                        .header("X-Correlation-Id", CORRELATION.toString())
                        .contentType("application/json")
                        .content("{\"serviceId\":\"" + serviceId
                                + "\",\"subscriberFields\":{\"meterNumber\":\"meter-e2e-1\"}}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Correlation-Id", CORRELATION.toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.total.amount")
                        .value("100.00"))
                .andReturn();
        var quoteId = JSON.readTree(inquiry.getResponse().getContentAsString()).path("quoteId").asText();
        assertEquals(1, INQUIRIES.get());

        var body = "{\"quoteId\":\"" + quoteId + "\",\"idempotencyKey\":\"journey-key-1\"}";
        var created = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/payments")
                        .header("Authorization", "Bearer " + ownerSession.token().value())
                        .header("X-Correlation-Id", CORRELATION.toString())
                        .contentType("application/json").content(body))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state")
                        .value("COMPLETED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.receiptReference")
                        .value(org.hamcrest.Matchers.startsWith("receipt-")))
                .andReturn();
        var view = JSON.readTree(created.getResponse().getContentAsString());
        var reference = view.path("reference").asText();
        assertEquals("/api/v1/payments/" + reference,
                created.getResponse().getHeader("Location"));
        assertEquals(1, SUBMISSIONS.get());
        assertEquals(new BigDecimal("100.00"), wallet.balance(ownerWallet).available().amount());
        assertEquals(new BigDecimal("0.00"), wallet.balance(ownerWallet).held().amount());
        var auditCount = count("SELECT count(*) FROM audit_log_entries WHERE source_module = 'PAYMENT' "
                + "AND object_reference = ?", paymentId(reference).toString());
        org.junit.jupiter.api.Assertions.assertTrue(auditCount >= 4,
                "payment admission, dispatch, and outcome actions should be audited");

        var replay = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/payments")
                        .header("Authorization", "Bearer " + ownerSession.token().value())
                        .contentType("application/json").content(body))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reference")
                        .value(reference))
                .andReturn();
        assertEquals(reference, JSON.readTree(replay.getResponse().getContentAsString()).path("reference").asText());
        assertEquals(1, SUBMISSIONS.get(), "a replay must not resubmit to the biller");
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'HOLD'",
                paymentId(reference)));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                paymentId(reference)));
        assertEquals(1, count("SELECT count(*) FROM payment_notification_outcomes WHERE payment_id = ?",
                paymentId(reference)));
        assertEquals(auditCount, count("SELECT count(*) FROM audit_log_entries WHERE source_module = 'PAYMENT' "
                + "AND object_reference = ?", paymentId(reference).toString()),
                "a replay must not append another payment audit event");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/payments/" + reference)
                        .header("Authorization", "Bearer " + ownerSession.token().value()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state")
                        .value("COMPLETED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.receiptReference")
                        .value(view.path("receiptReference").asText()));

        var otherPhone = "0100123" + String.format("%04d", PHONE_SUFFIX.incrementAndGet());
        registration.register(new RegistrationCommand("Other Journey Customer", otherPhone, password));
        var otherSession = authentication.login(new AuthenticationUseCases.LoginCommand(otherPhone, password,
                new CorrelationId(UUID.randomUUID())));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/payments/" + reference)
                        .header("Authorization", "Bearer " + otherSession.token().value()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("NOT_FOUND"));
        assertNotEquals(owner.accountId(), otherSession.accountId());
    }

    @Test
    void httpMapsAdmissionConflictsExpiryOwnershipAndBlocks() throws Exception {
        var owner = actor("REST Admission Owner", true);
        var other = actor("REST Admission Other", true);
        var service = createService();
        var firstQuote = inquire(owner.token(), service, "conflict-one");
        var secondQuote = inquire(owner.token(), service, "conflict-two");
        submit(owner.token(), firstQuote, "same-key").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated());
        submit(owner.token(), secondQuote, "same-key").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());

        var expired = insertExpiredQuote(owner.accountId(), service);
        submit(owner.token(), expired, "expired-key").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isGone());

        var foreignQuote = inquire(owner.token(), service, "foreign-quote");
        submit(other.token(), foreignQuote, "foreign-key").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        submit(owner.token(), UUID.randomUUID().toString(), "missing-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());

        var blockedQuote = inquire(owner.token(), service, "blocked");
        jdbc.update("INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at) "
                + "VALUES (?, ?, 'MANUAL', 'REST_TEST_BLOCK', CURRENT_TIMESTAMP)", UUID.randomUUID(), owner.accountId());
        submit(owner.token(), blockedQuote, "blocked-key").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test
    void httpPersistsProviderFailureUnknownRecoveryAndSafeRepresentations() throws Exception {
        var owner = actor("REST Outcome Owner", true);
        var service = createService();

        NEXT_PAYMENT_OUTCOME.set("DEFINITIVELY_FAILED");
        var declinedQuote = inquire(owner.token(), service, "declined");
        var declined = submit(owner.token(), declinedQuote, "declined-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("REFUNDED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.receiptReference").doesNotExist())
                .andReturn();
        var declinedView = JSON.readTree(declined.getResponse().getContentAsString());
        var declinedId = paymentId(declinedView.path("reference").asText());
        assertEquals(new BigDecimal("200.00"), wallet.balance(owner.walletId()).available().amount());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'", declinedId));
        org.junit.jupiter.api.Assertions.assertFalse(declinedView.has("resultCode"),
                "unrecognized provider reason codes must not be exposed to customers");

        NEXT_PAYMENT_OUTCOME.set("DELAY_CONFIRMED");
        DELAY_METER.set("timeout-recovery");
        var unknownQuote = inquire(owner.token(), service, "timeout-recovery");
        var unknown = submit(owner.token(), unknownQuote, "unknown-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("UNKNOWN"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.receiptReference").doesNotExist())
                .andReturn();
        var unknownView = JSON.readTree(unknown.getResponse().getContentAsString());
        var unknownReference = unknownView.path("reference").asText();
        var unknownId = paymentId(unknownReference);
        assertEquals(new BigDecimal("100.00"), wallet.balance(owner.walletId()).available().amount());
        assertEquals(new BigDecimal("100.00"), wallet.balance(owner.walletId()).held().amount());
        jdbc.update("UPDATE status_inquiry_attempts SET due_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                + "WHERE payment_id = ? AND attempt_no = 1", unknownId);
        Thread.sleep(700); // let the deterministic provider finish its timed-out submission and save status evidence
        recoveryWorker.recoverDue();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/payments/" + unknownReference)
                        .header("Authorization", "Bearer " + owner.token()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("COMPLETED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.receiptReference").exists());
        assertEquals(2, SUBMISSIONS.get(), "status recovery must not resubmit the payment");
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", unknownId));
        org.junit.jupiter.api.Assertions.assertFalse(JSON.readTree(unknown.getResponse().getContentAsString())
                .has("resultCode"), "internal provider status codes must not be exposed");
    }

    @Test
    void httpAgentCommissionConcurrencyFraudAndInsufficientFundsArePersistedOnce() throws Exception {
        var agent = actor("REST Agent", true);
        jdbc.update("UPDATE accounts SET role = 'AGENT' WHERE account_id = ?", agent.accountId());
        var service = createService();
        var agentQuote = inquire(agent.token(), service, "agent-paid");
        var agentResult = submit(agent.token(), agentQuote, "agent-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("COMPLETED"))
                .andReturn();
        var agentId = paymentId(JSON.readTree(agentResult.getResponse().getContentAsString()).path("reference").asText());
        assertEquals(1, count("SELECT count(*) FROM commission_awards WHERE payment_id = ?", agentId));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'COMMISSION'", agentId));

        var concurrentOwner = actor("REST Concurrent", true);
        var concurrentQuote = inquire(concurrentOwner.token(), service, "concurrent");
        var submissionsBeforeConcurrentCall = SUBMISSIONS.get();
        var body = "{\"quoteId\":\"" + concurrentQuote + "\",\"idempotencyKey\":\"concurrent-key\"}";
        var executor = Executors.newFixedThreadPool(2);
        try {
            var ready = new java.util.concurrent.CountDownLatch(2);
            var start = new java.util.concurrent.CountDownLatch(1);
            var attempts = java.util.List.of(1, 2).stream().map(ignored -> executor.submit(() -> {
                ready.countDown(); start.await();
                return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/api/v1/payments").header("Authorization", "Bearer " + concurrentOwner.token())
                                .contentType("application/json").content(body)).andReturn();
            })).toList();
            ready.await(); start.countDown();
            var first = attempts.get(0).get(); var second = attempts.get(1).get();
            assertTrue(Set.of(200, 201).contains(first.getResponse().getStatus()));
            assertTrue(Set.of(200, 201).contains(second.getResponse().getStatus()));
            var firstReference = JSON.readTree(first.getResponse().getContentAsString()).path("reference").asText();
            var secondReference = JSON.readTree(second.getResponse().getContentAsString()).path("reference").asText();
            assertEquals(firstReference, secondReference);
            var concurrentId = paymentId(firstReference);
            assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'HOLD'", concurrentId));
            assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'", concurrentId));
            assertEquals(submissionsBeforeConcurrentCall + 1, SUBMISSIONS.get(),
                    "identical concurrent requests must dispatch the provider payment once");
        } finally { executor.shutdownNow(); }

        var poor = actor("REST Insufficient", false);
        var poorQuote = inquire(poor.token(), service, "insufficient");
        var poorResult = submit(poor.token(), poorQuote, "poor-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("REJECTED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.resultCode").value("INSUFFICIENT_FUNDS"))
                .andReturn();
        var poorId = paymentId(JSON.readTree(poorResult.getResponse().getContentAsString()).path("reference").asText());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payment_id = ? AND status = 'REJECTED'", poorId));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ?", poorId));

        var fraud = actor("REST Fraud", true);
        var fraudQuote = inquire(fraud.token(), service, "fraud-limit");
        var fraudResult = submit(fraud.token(), fraudQuote, "fraud-key")
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("REJECTED"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.resultCode").value("PAYMENT_ABOVE_MAXIMUM"))
                .andReturn();
        var fraudId = paymentId(JSON.readTree(fraudResult.getResponse().getContentAsString()).path("reference").asText());
        assertEquals(1, count("SELECT count(*) FROM payments WHERE payment_id = ? AND status = 'REJECTED'", fraudId));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ?", fraudId));
    }

    private static String timestamp() {
        return Long.toString(Instant.now().getEpochSecond());
    }

    private static String frame(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length + ":" + value;
    }

    private static MockHttpServletRequestBuilder signed(String body, String sent, String id) throws Exception {
        return signed(body, sent, id, "8:TopUpNet4:POST" + frame(PATH));
    }

    private static MockHttpServletRequestBuilder signed(String body, String sent, String id, String context)
            throws Exception {
        String message = "PAYLINK-MOCK-CALLBACK-V1\n" + frame(sent) + frame(id) + context
                + "16:application/json" + frame(body);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(CALLBACK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        return post(PATH).contentType("application/json").content(body.getBytes(StandardCharsets.UTF_8))
                .header(TIMESTAMP, sent).header(DELIVERY, id).header(SIGNATURE, "v1=" + signature);
    }

    private String accepted(Actor owner) throws Exception {
        var quote = inquire(owner.token(), createService("TopUpNet"), "1234567890");
        var response = submit(owner.token(), quote, UUID.randomUUID().toString())
                .andExpect(status().isCreated()).andReturn().getResponse();
        var body = JSON.readTree(response.getContentAsString());
        assertEquals("SENT_TO_BILLER", body.path("state").asText());
        assertEquals(new BigDecimal("102.50"), wallet.balance(owner.walletId()).held().amount());
        return body.path("reference").asText();
    }

    private String callback(String ref, String outcome) throws Exception {
        var row = jdbc.queryForMap("SELECT q.provider_service_code, q.inquiry_evidence_ref "
                + "FROM payment_quotes q JOIN payments p USING (quote_id) WHERE p.public_reference = ?", ref);
        var framed = String.join("\0", "tn-p-", ref, outcome, row.get("provider_service_code").toString(),
                "100.00", row.get("inquiry_evidence_ref").toString(), "meterNumber", "1234567890");
        var digest = java.security.MessageDigest.getInstance("SHA-256").digest(framed.getBytes(StandardCharsets.UTF_8));
        return JSON.writeValueAsString(Map.of("correlation", ref, "eventId", "tn-event-" + ref,
                "providerTransactionReference", "tn-" + ref, "occurredAt", "2026-12-17T12:00:00Z",
                "outcome", outcome, "evidenceReference", "tn-p-" + HexFormat.of().formatHex(digest)));
    }

    private int deliver(String ref, String body) throws Exception {
        return mvc.perform(signed(body, timestamp(), "tn-event-" + ref)).andReturn().getResponse().getStatus();
    }

    private String state(String ref) {
        return jdbc.queryForObject("SELECT status FROM payments WHERE public_reference = ?", String.class, ref);
    }

    @Test
    void signedReplayAndConflictingDeliveryNeverDoubleCharge() throws Exception {
        var owner = actor("Mobile Customer", true);
        var ref = accepted(owner);
        var body = callback(ref, "success");
        var forged = signed(body, timestamp(), "tn-event-" + ref).content(body + " ");
        mvc.perform(forged).andExpect(status().isUnauthorized());
        mvc.perform(signed(body, "1", "tn-event-" + ref)).andExpect(status().isUnauthorized());
        assertEquals("SENT_TO_BILLER", state(ref));
        assertEquals(0, count("SELECT count(*) FROM biller_callback_receipts WHERE provider_correlation=?", ref));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> deliver(ref, body));
            var second = pool.submit(() -> deliver(ref, body));
            assertEquals(200, first.get());
            assertEquals(200, second.get());
        }
        assertEquals(409, deliver(ref, callback(ref, "failed")));
        assertEquals("COMPLETED", state(ref));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id=? AND kind='CAPTURE'",
                paymentId(ref)));
        assertEquals(1, count("SELECT count(*) FROM biller_callback_receipts WHERE provider_correlation=?", ref));
        assertEquals(new BigDecimal("97.50"), wallet.balance(owner.walletId()).available().amount());
        assertEquals(new BigDecimal("0.00"), wallet.balance(owner.walletId()).held().amount());
    }

    @Test
    void rollbackThenRetryFailureReleasesOnce() throws Exception {
        var owner = actor("Failure Customer", true);
        var ref = accepted(owner);
        var body = callback(ref, "failed");
        jdbc.execute("ALTER TABLE audit_log_entries ADD CONSTRAINT test_rollback_callback "
                + "CHECK (action <> 'CALLBACK_APPLIED') NOT VALID");
        try {
            assertTrue(deliver(ref, body) >= 400);
            assertEquals("SENT_TO_BILLER", state(ref));
            assertEquals(0, count("SELECT count(*) FROM biller_callback_receipts WHERE provider_correlation=?", ref));
            assertEquals(new BigDecimal("102.50"), wallet.balance(owner.walletId()).held().amount());
        } finally {
            jdbc.execute("ALTER TABLE audit_log_entries DROP CONSTRAINT test_rollback_callback");
        }
        assertEquals(200, deliver(ref, body));
        assertEquals(200, deliver(ref, body));
        assertEquals("REFUNDED", state(ref));
        assertEquals(new BigDecimal("200.00"), wallet.balance(owner.walletId()).available().amount());
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id=? AND kind='RELEASE'",
                paymentId(ref)));
    }

    @Test
    void suppressedCallbackAndConcurrentStatusUseSameEvidence() throws Exception {
        for (boolean race : new boolean[] {false, true}) {
            var owner = actor("Recovery Customer", true);
            var ref = accepted(owner);
            var body = callback(ref, "success");
            jdbc.update("UPDATE status_inquiry_attempts SET due_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                    + "WHERE payment_id = ? AND attempt_no = 1", paymentId(ref));
            try (var pool = Executors.newFixedThreadPool(2)) {
                var statusRead = pool.submit(recoveryWorker::recoverDue);
                if (race) {
                    assertEquals(200, deliver(ref, body));
                }
                statusRead.get();
            }
            assertEquals("COMPLETED", state(ref));
            assertEquals(200, deliver(ref, body));
            assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id=? AND kind='CAPTURE'",
                    paymentId(ref)));
        }
    }

    @Test
    void waterPaymentUsesRealXmlAndCannotBeSettledByMobileProvider() throws Exception {
        var owner = actor("Water Customer", true);
        var quote = inquire(owner.token(), createService("AquaCo"), "1234567890");
        var response = submit(owner.token(), quote, "water-payment")
                .andExpect(status().isCreated()).andReturn().getResponse();
        var ref = JSON.readTree(response.getContentAsString()).path("reference").asText();
        assertEquals("COMPLETED", state(ref));
        assertEquals(409, deliver(ref, callback(ref, "failed")));
        assertEquals(1, count("SELECT count(*) FROM financial_movements WHERE payment_id=? AND kind='CAPTURE'",
                paymentId(ref)));
    }

    @Test
    void earlyCallbackSettlesCommittedDispatchBeforeAcceptanceArrives() throws Exception {
        var owner = actor("Early Customer", true);
        var quote = inquire(owner.token(), createService("TopUpNet"), "1234567890");
        var caller = new com.paylink.paylink.auth.api.ActorContext.Authenticated(
                new com.paylink.paylink.shared.AccountIdentity.AccountId(owner.accountId()),
                com.paylink.paylink.shared.AccountIdentity.AccountRole.CUSTOMER, new CorrelationId(UUID.randomUUID()));
        var command = new com.paylink.paylink.payments.api.PaymentUseCases.PayCommand(
                new com.paylink.paylink.payments.api.PaymentUseCases.QuoteId(UUID.fromString(quote)), "early");
        var ref = admission.admit(command, caller).payment().reference();
        var claim = dispatch.claim(ref, caller).orElseThrow();
        var accepted = adapters.stream().filter(a -> a.code().equals("TopUpNet")).findFirst().orElseThrow().submit(claim.request());
        assertEquals("PENDING", accepted.kind().name());
        assertEquals(200, deliver(ref.value(), callback(ref.value(), "success")));
        var late = outcomes.apply(new com.paylink.paylink.payments.api.PaymentUseCases.OutcomeEvidence(ref, "TopUpNet",
                com.paylink.paylink.payments.api.PaymentUseCases.EvidenceSource.BILLER_SUBMISSION,
                com.paylink.paylink.payments.api.PaymentUseCases.EvidenceKind.PENDING, accepted.reasonCode(),
                accepted.evidence().map(e -> e.reference()), Instant.now(), caller.correlationId(),
                java.util.Optional.empty()));
        assertEquals("COMPLETED", late.current().state().name());
        assertEquals(0, count("SELECT count(*) FROM status_inquiry_attempts WHERE payment_id=?", paymentId(ref.value())));
        var support = actor("Support Reader", false);
        jdbc.update("UPDATE accounts SET role = 'SUPPORT' WHERE account_id = ?", support.accountId());
        var path = "/api/v1/support/payments/" + ref.value() + "/history";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization", "Bearer " + owner.token())).andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization", "Bearer " + support.token())).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$[-1].state").value("COMPLETED"));
    }

    @Autowired private com.paylink.paylink.payments.domain.PaymentAdmissionService admission;
    @Autowired private com.paylink.paylink.payments.domain.PaymentDispatchTransactions dispatch;
    @Autowired private com.paylink.paylink.payments.domain.PaymentOutcomeProcessor outcomes;
    @Autowired private java.util.List<com.paylink.paylink.integration.api.BillerAdapter> adapters;

    @Test
    void waterRejectionReleasesHoldAndUncertainSubmissionsRecoverFromProviderStatus() throws Exception {
        for (var meter : List.of("WATER-REFUSED", "WATER-TIMEOUT", "MOBILE-AMBIGUOUS")) {
            var owner = actor("Fault Customer", true);
            var service = createService(meter.startsWith("WATER") ? "AquaCo" : "TopUpNet");
            var quote = inquire(owner.token(), service, meter);
            var response = submit(owner.token(), quote, "fault-" + meter)
                    .andExpect(status().isCreated()).andReturn().getResponse();
            var body = JSON.readTree(response.getContentAsString());
            var id = paymentId(body.path("reference").asText());
            if (meter.equals("WATER-REFUSED")) {
                assertEquals("REFUNDED", body.path("state").asText());
                assertEquals("BILL_AMOUNT_EXCEEDED", body.path("resultCode").asText());
                assertEquals(new BigDecimal("200.00"), wallet.balance(owner.walletId()).available().amount());
                assertEquals(1, count("SELECT count(*) FROM financial_movements "
                        + "WHERE payment_id=? AND kind='RELEASE'", id));
                assertEquals(1, count("SELECT count(*) FROM payment_status_history "
                        + "WHERE payment_id=? AND to_status='FAILED'", id));
                assertEquals(1, count("SELECT count(*) FROM payment_status_history "
                        + "WHERE payment_id=? AND to_status='REFUNDED'", id));
                assertEquals(1, count("SELECT count(*) FROM notification_deliveries "
                        + "WHERE payment_id=? AND channel='SMS' "
                        + "AND message LIKE '%amount exceeds the current bill amount%'", id));
            } else {
                assertEquals("UNKNOWN", body.path("state").asText());
                assertEquals(new BigDecimal("102.50"), wallet.balance(owner.walletId()).held().amount());
                jdbc.update("UPDATE status_inquiry_attempts SET due_at=CURRENT_TIMESTAMP - INTERVAL '1 second' "
                        + "WHERE payment_id=? AND attempt_no=1", id);
                recoveryWorker.recoverDue();
                assertEquals("COMPLETED", state(body.path("reference").asText()));
                assertEquals(1, count("SELECT count(*) FROM financial_movements "
                        + "WHERE payment_id=? AND kind='CAPTURE'", id));
            }
            assertEquals(new BigDecimal("0.00"), wallet.balance(owner.walletId()).held().amount());
        }
    }

    @Test
    void completedPaymentStaysCompletedWhenSmsRetriesExhaust() throws Exception {
        drainNotifications();
        var channels = notificationProperties.getEnabledChannels();
        var disposition = notificationProperties.getSimulatedDisposition();
        var retryDelay = notificationProperties.getRetryDelay();
        try {
            notificationProperties.setEnabledChannels(Set.of(NotificationChannel.SMS));
            notificationProperties.setSimulatedDisposition(
                    NotificationsProperties.SimulatedDisposition.RETRYABLE_FAILURE);
            notificationProperties.setRetryDelay(java.time.Duration.ZERO);

            var owner = actor("Notification Outage Customer", true);
            var service = createService();
            var quote = inquire(owner.token(), service, "SMS-OUTAGE");
            var response = submit(owner.token(), quote, "sms-outage-" + UUID.randomUUID())
                    .andExpect(status().isCreated()).andReturn().getResponse();
            var body = JSON.readTree(response.getContentAsString());
            var id = paymentId(body.path("reference").asText());

            assertEquals("COMPLETED", body.path("state").asText());
            assertEquals(new BigDecimal("100.00"), wallet.balance(owner.walletId()).available().amount());
            assertEquals(new BigDecimal("0.00"), wallet.balance(owner.walletId()).held().amount());
            assertEquals(1, count("SELECT count(*) FROM financial_movements "
                    + "WHERE payment_id=? AND kind='CAPTURE'", id));
            for (int attempt = 0; attempt < 4; attempt++) assertTrue(notifications.dispatchOne());
            assertFalse(notifications.dispatchOne());
            assertEquals("FAILED", jdbc.queryForObject(
                    "SELECT delivery_state FROM notification_deliveries WHERE payment_id=? AND channel='SMS'",
                    String.class, id));
            assertEquals(4, count("SELECT count(*) FROM notification_delivery_attempts a "
                    + "JOIN notification_deliveries d USING (notification_id) "
                    + "WHERE d.payment_id=? AND d.channel='SMS'", id));
            assertEquals("COMPLETED", state(body.path("reference").asText()));
            assertEquals(new BigDecimal("0.00"), wallet.balance(owner.walletId()).held().amount());
            assertEquals(1, count("SELECT count(*) FROM financial_movements "
                    + "WHERE payment_id=? AND kind='CAPTURE'", id));
        } finally {
            notificationProperties.setEnabledChannels(channels);
            notificationProperties.setSimulatedDisposition(disposition);
            notificationProperties.setRetryDelay(retryDelay);
        }
    }

    private void drainNotifications() {
        var previous = notificationProperties.getSimulatedDisposition();
        notificationProperties.setSimulatedDisposition(NotificationsProperties.SimulatedDisposition.DELIVERED);
        try {
            for (int attempt = 0; attempt < 500 && notifications.dispatchOne(); attempt++) { }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM notification_deliveries "
                    + "WHERE delivery_state IN ('PENDING', 'PROCESSING')", Integer.class));
        } finally {
            notificationProperties.setSimulatedDisposition(previous);
        }
    }

    private Actor actor(String name, boolean fund) {
        var phone = "0100123" + String.format("%04d", PHONE_SUFFIX.incrementAndGet());
        var password = "REST journey password";
        var account = registration.register(new RegistrationCommand(name, phone, password));
        var session = authentication.login(new AuthenticationUseCases.LoginCommand(phone, password,
                new CorrelationId(UUID.randomUUID())));
        var walletId = account.personalWalletId().orElseThrow();
        if (fund) seedFunds(walletId.value(), "200.00");
        return new Actor(account.accountId().value(), walletId, session.token().value());
    }

    private record Actor(UUID accountId, WalletId walletId, String token) { }

    private String inquire(String token, UUID service, String meter) throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/payments/inquiries").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content("{\"serviceId\":\"" + service
                                + "\",\"subscriberFields\":{\"meterNumber\":\"" + meter + "\"}}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                .andReturn();
        return JSON.readTree(response.getResponse().getContentAsString()).path("quoteId").asText();
    }

    private org.springframework.test.web.servlet.ResultActions submit(String token, String quote, String key) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/payments")
                .header("Authorization", "Bearer " + token).contentType("application/json")
                .content("{\"quoteId\":\"" + quote + "\",\"idempotencyKey\":\"" + key + "\"}"));
    }

    private UUID createService() {
        return createService("ElectroCo");
    }

    private UUID createService(String code) {
        var existingBiller = jdbc.query("SELECT biller_id FROM billers WHERE code = ?",
                result -> result.next() ? result.getObject(1, UUID.class) : null, code);
        var billerId = existingBiller == null ? UUID.randomUUID() : existingBiller;
        var serviceId = UUID.randomUUID();
        if (existingBiller == null) {
            jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, ?)", billerId, code,
                    "REST E2E Biller");
        }
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, ?, 'Electricity')", serviceId, billerId, code + "-" + serviceId);
        jdbc.update("INSERT INTO service_input_fields (service_id, field_name, required, max_length) "
                + "VALUES (?, 'meterNumber', true, 32)", serviceId);
        jdbc.update("INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee, active) "
                + "VALUES (?, ?, 'FIXED', 2.50, true)", UUID.randomUUID(), serviceId);
        return serviceId;
    }

    private String insertExpiredQuote(UUID payer, UUID service) {
        var quote = UUID.randomUUID();
        jdbc.update("INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code, "
                + "provider_service_code, subscriber_fields, principal, fee, total, pricing_business_date, "
                + "pricing_evidence_ref, inquiry_evidence_ref, created_at, expires_at) "
                + "SELECT ?, ?, service.service_id, service.biller_id, biller.code, service.provider_service_code, "
                + "jsonb_build_object('meterNumber', 'expired'), 97.50, 2.50, 100.00, CURRENT_DATE, 'test-pricing', "
                + "'test-inquiry', CURRENT_TIMESTAMP - INTERVAL '2 minutes', CURRENT_TIMESTAMP - INTERVAL '1 minute' "
                + "FROM biller_services service JOIN billers biller USING (biller_id) WHERE service.service_id = ?",
                quote, payer, service);
        return quote.toString();
    }

    private void seedFunds(UUID walletId, String amountValue) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var amount = new BigDecimal(amountValue);
            var available = jdbc.queryForObject("SELECT ledger_account_id FROM ledger_accounts "
                    + "WHERE wallet_id = ? AND kind = 'AVAILABLE'", UUID.class, walletId);
            var clearingId = UUID.randomUUID();
            jdbc.update("INSERT INTO ledger_accounts (ledger_account_id, kind, system_code) "
                    + "VALUES (?, 'CARD_CLEARING', ?)", clearingId, "REST_E2E_CLEARING." + clearingId);
            var topUpId = UUID.randomUUID();
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, status) "
                    + "VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')", topUpId, walletId,
                    "rest-e2e-" + topUpId, amount);
            var movementId = UUID.randomUUID();
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movementId, "rest-e2e-seed:" + movementId,
                    walletId, topUpId);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movementId, clearingId, amount.negate(), movementId,
                    available, amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movementId);
        });
    }

    private int count(String sql, Object... parameters) {
        return jdbc.queryForObject(sql, Integer.class, parameters);
    }

    private static UUID paymentId(String reference) {
        return UUID.fromString(reference.substring("PAY-".length()));
    }

    private static synchronized void ensureProvider() {
        if (provider != null) {
            return;
        }
        try {
            provider = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            provider.setExecutor(Executors.newCachedThreadPool(task -> {
                var thread = new Thread(task, "rest-journey-provider-mock");
                thread.setDaemon(true);
                return thread;
            }));
            provider.createContext("/", PaymentRestJourneyIT::handleProvider);
            provider.start();
        } catch (IOException failure) {
            throw new IllegalStateException("Could not start REST journey provider", failure);
        }
    }

    private static void handleProvider(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            var path = exchange.getRequestURI().getPath();
            if ("/v1/inquiries".equals(path) && "POST".equals(exchange.getRequestMethod())) {
                INQUIRIES.incrementAndGet();
                var service = request.path("providerServiceCode").asText();
                var meter = request.path("meterNumber").asText();
                var trace = request.path("traceId").asText();
                var principal = "fraud-limit".equals(meter) ? "6000.00" : "97.50";
                var data = JSON.createObjectNode().put("providerServiceCode", service).put("meterNumber", meter)
                        .put("principal", principal);
                var response = JSON.createObjectNode().put("outcome", "QUOTED").put("reasonCode", "quoted")
                        .put("principal", principal);
                response.set("evidence", evidence("INQUIRY", trace, "QUOTED", data));
                write(exchange, 200, JSON.writeValueAsString(response));
                return;
            }
            if (path.startsWith("/v1/payments/") && "GET".equals(exchange.getRequestMethod())) {
                var correlation = path.substring(path.lastIndexOf('/') + 1);
                var result = PROVIDER_RESULTS.get(correlation);
                write(exchange, result == null ? 404 : 200, result == null ? "{}" : result);
                return;
            }
            if ("/v1/payments".equals(path) && "POST".equals(exchange.getRequestMethod())) {
                SUBMISSIONS.incrementAndGet();
                var correlation = request.path("correlation").asText();
                var data = JSON.createObjectNode().put("providerServiceCode", request.path("providerServiceCode").asText())
                        .put("meterNumber", request.path("meterNumber").asText())
                        .put("principal", request.path("principal").asText())
                        .put("quotedEvidenceReference", request.path("quotedEvidenceReference").asText());
                var desired = NEXT_PAYMENT_OUTCOME.get();
                var outcome = "DEFINITIVELY_FAILED".equals(desired) ? desired : "CONFIRMED";
                var response = JSON.createObjectNode().put("outcome", outcome).put("correlation", correlation)
                        .put("reasonCode", "DEFINITIVELY_FAILED".equals(outcome) ? "biller-declined" : "confirmed");
                if ("CONFIRMED".equals(outcome)) response.put("receiptReference", "receipt-rest-e2e-1");
                response.set("operationData", data);
                response.set("evidence", evidence("PAYMENT", correlation, outcome, data));
                PROVIDER_RESULTS.put(correlation, JSON.writeValueAsString(response));
                if (request.path("meterNumber").asText().equals(DELAY_METER.get())) {
                    try { Thread.sleep(700); } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                write(exchange, 200, JSON.writeValueAsString(response));
                return;
            }
            write(exchange, 404, "{}");
        } catch (RuntimeException failure) {
            write(exchange, 500, "{}");
        }
    }

    private static JsonNode evidence(String operation, String correlation, String result,
            tools.jackson.databind.JsonNode operationData) {
        var evidence = JSON.createObjectNode().put("reference", "evidence-" + UUID.randomUUID())
                .put("operation", operation).put("correlation", correlation).put("result", result);
        evidence.set("operationData", operationData);
        return evidence;
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
