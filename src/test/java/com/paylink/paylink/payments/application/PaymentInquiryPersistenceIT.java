package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.PaylinkApplication;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.InquiryProblem;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaymentInquiryPersistenceIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final Instant DEFAULT_NOW = Instant.parse("2026-12-07T22:02:03.123456789Z");
    private static final Instant TRUNCATED_NOW = Instant.parse("2026-12-07T22:02:03.123456Z");
    private static final LocalDate CAIRO_DATE = LocalDate.of(2026, 12, 8);
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(7000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    private static HttpServer mockElectroCoServer;
    private static final AtomicInteger HTTP_STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> HTTP_BODY = new AtomicReference<>("{}");
    private static final AtomicInteger HTTP_CALLS = new AtomicInteger(0);
    private static final AtomicReference<Duration> HTTP_DELAY = new AtomicReference<>(Duration.ZERO);

    @Autowired
    private PaymentInquiryService inquiryService;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private RecordingBillerAdapter recordingAdapter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeAll
    static void startMockElectroCoServer() throws IOException {
        mockElectroCoServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        mockElectroCoServer.setExecutor(Executors.newCachedThreadPool());
        mockElectroCoServer.createContext("/", PaymentInquiryPersistenceIT::handleHttp);
        mockElectroCoServer.start();
    }

    @AfterAll
    static void stopMockElectroCoServer() {
        if (mockElectroCoServer != null) {
            mockElectroCoServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("electroco.v1.base-url",
                () -> "http://localhost:" + mockElectroCoServer.getAddress().getPort());
        registry.add("electroco.v1.inquiry-timeout", () -> "PT0.3S");
    }

    @BeforeEach
    void resetFixtures() {
        clock.set(DEFAULT_NOW);
        recordingAdapter.reset();
        HTTP_STATUS.set(200);
        HTTP_BODY.set("{}");
        HTTP_CALLS.set(0);
        HTTP_DELAY.set(Duration.ZERO);
    }

    @Test
    void registersProductionPaymentFacadeAlongsideFocusedInquiryService() {
        assertNotNull(inquiryService);
        assertEquals(1, context.getBeansOfType(PaymentUseCases.class).size());
        assertTrue(context.getBean(PaymentUseCases.class) instanceof PaymentFacade);
    }

    @Test
    void customerInquiryCommitsQuoteInPostgresOutsideProviderTransaction() {
        var payer = insertAccount(AccountRole.CUSTOMER);
        var catalog = insertMockBillerService(true);
        var fields = Map.of("meterNumber", "00012345");
        long quotesBefore = count("payment_quotes");

        var view = inquiryService.inquire(new InquiryCommand(catalog.serviceId(), fields),
                actor(payer, AccountRole.CUSTOMER));

        var offered = assertInstanceOf(OfferedQuote.class, view);
        assertFalse(recordingAdapter.txActiveDuringInquire.get(),
                "Provider inquiry must execute outside database transaction");
        assertEquals(0, recordingAdapter.submitCalls.get());
        assertEquals(0, recordingAdapter.statusCalls.get());
        assertEquals(catalog.serviceId(), offered.serviceId());
        assertEquals(egp("350.00"), offered.principal());
        assertEquals(egp("2.50"), offered.fee());
        assertEquals(egp("352.50"), offered.total());
        assertEquals(TRUNCATED_NOW.plusSeconds(300), offered.expiresAt());

        assertEquals(quotesBefore + 1, count("payment_quotes"));
        assertEquals(0, countForPayer("payments", payer));
        assertEquals(0, countForPayer("payment_attempts", payer));

        var row = jdbc.queryForMap("""
                SELECT quote_id, payer_account_id, service_id, biller_id, biller_code, provider_service_code,
                       subscriber_fields->>'meterNumber' AS meter, principal, fee, total, currency,
                       pricing_business_date, pricing_evidence_ref, inquiry_evidence_ref, created_at, expires_at
                FROM payment_quotes WHERE quote_id = ?
                """, offered.quoteId().value());
        assertEquals(payer.value(), row.get("payer_account_id"));
        assertEquals(catalog.serviceId().value(), row.get("service_id"));
        assertEquals(catalog.billerId(), row.get("biller_id"));
        assertEquals(catalog.billerCode(), row.get("biller_code"));
        assertEquals(catalog.providerServiceCode(), row.get("provider_service_code"));
        assertEquals("00012345", row.get("meter"));
        assertEquals(new BigDecimal("350.00"), row.get("principal"));
        assertEquals(new BigDecimal("2.50"), row.get("fee"));
        assertEquals(new BigDecimal("352.50"), row.get("total"));
        assertEquals("EGP", row.get("currency"));
        assertEquals(java.sql.Date.valueOf(CAIRO_DATE), row.get("pricing_business_date"));
        assertEquals("fee-rule:" + catalog.feeRuleId(), row.get("pricing_evidence_ref"));
        assertEquals("ev-mock-quote-1", row.get("inquiry_evidence_ref"));
        assertEquals(TRUNCATED_NOW, ((java.sql.Timestamp) row.get("created_at")).toInstant());
        assertEquals(TRUNCATED_NOW.plusSeconds(300), ((java.sql.Timestamp) row.get("expires_at")).toInstant());
    }

    @Test
    void rejectsInquiryInsideCallerTransactionBeforeProviderOrQuotePersistence() {
        var payer = insertAccount(AccountRole.CUSTOMER);
        var catalog = insertMockBillerService(true);
        var quotesBefore = count("payment_quotes");
        var providerCallsBefore = recordingAdapter.inquireCalls.get();
        var transaction = new TransactionTemplate(transactionManager);

        assertThrows(IllegalTransactionStateException.class, () -> transaction.executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            inquiryService.inquire(new InquiryCommand(catalog.serviceId(), Map.of("meterNumber", "00012345")),
                    actor(payer, AccountRole.CUSTOMER));
        }));

        assertEquals(providerCallsBefore, recordingAdapter.inquireCalls.get());
        assertEquals(quotesBefore, count("payment_quotes"));
    }

    @Test
    void agentInquiryAndActivePromotionAndBlockedAccountDoNotBlockInquiry() {
        var agent = insertAccount(AccountRole.AGENT);
        jdbc.update("""
                INSERT INTO account_blocks (block_id, account_id, kind, reason_code, starts_at)
                VALUES (?, ?, 'MANUAL', 'TEST_BLOCK', CURRENT_TIMESTAMP - INTERVAL '1 minute')
                """, UUID.randomUUID(), agent.value());
        var catalog = insertCatalogService("PromoMock-" + UUID.randomUUID(), "ELECTRICITY", true, true);
        var promoService = insertServiceForBiller(ensureMockBillerId(), "PROMO-" + UUID.randomUUID(), true);
        var promotionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO promotions (promotion_id, biller_id, starts_on, ends_on, active)
                VALUES (?, ?, ?, ?, true)
                """, promotionId, promoService.billerId(), CAIRO_DATE.minusDays(1), CAIRO_DATE.plusDays(1));

        var offered = assertInstanceOf(OfferedQuote.class, inquiryService.inquire(
                new InquiryCommand(promoService.serviceId(), Map.of("meterNumber", "0099")),
                actor(agent, AccountRole.AGENT)));

        assertEquals(egp("350.00"), offered.principal());
        assertEquals(egp("0.00"), offered.fee());
        assertEquals(egp("350.00"), offered.total());
        var evidence = jdbc.queryForObject(
                "SELECT pricing_evidence_ref FROM payment_quotes WHERE quote_id = ?",
                String.class, offered.quoteId().value());
        assertEquals("promotion:" + promotionId, evidence);
        jdbc.update("UPDATE promotions SET active = false WHERE promotion_id = ?", promotionId);
        assertNotNull(catalog);
    }

    @Test
    void rejectsAuthorizationAndCatalogAndValidationFailuresWithoutCreatingQuotes() {
        var customer = insertAccount(AccountRole.CUSTOMER);
        var admin = insertAccount(AccountRole.ADMIN);
        var active = insertMockBillerService(true);
        var inactiveService = insertMockBillerService(false);
        var inactiveBiller = insertCatalogService("Inactive-" + UUID.randomUUID(), "ELECTRICITY", false, true);
        long quotesBefore = count("payment_quotes");

        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(active.serviceId(), Map.of("meterNumber", "001")),
                new SystemActor("batch", new CorrelationId(UUID.randomUUID())))).error());
        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(active.serviceId(), Map.of("meterNumber", "001")),
                actor(admin, AccountRole.ADMIN))).error());
        assertEquals(Error.FORBIDDEN, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(active.serviceId(), Map.of("meterNumber", "001")),
                actor(customer, AccountRole.AGENT))).error());

        assertEquals(Error.NOT_FOUND, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(new ServiceId(UUID.randomUUID()), Map.of("meterNumber", "001")),
                actor(customer, AccountRole.CUSTOMER))).error());
        assertEquals(Error.NOT_FOUND, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(inactiveService.serviceId(), Map.of("meterNumber", "001")),
                actor(customer, AccountRole.CUSTOMER))).error());
        assertEquals(Error.NOT_FOUND, assertThrows(PaymentFailure.class, () -> inquiryService.inquire(
                new InquiryCommand(inactiveBiller.serviceId(), Map.of("meterNumber", "001")),
                actor(customer, AccountRole.CUSTOMER))).error());

        assertThrows(IllegalArgumentException.class, () -> inquiryService.inquire(
                new InquiryCommand(active.serviceId(), Map.of("wrongField", "001")),
                actor(customer, AccountRole.CUSTOMER)));
        assertThrows(IllegalArgumentException.class, () -> inquiryService.inquire(
                new InquiryCommand(active.serviceId(), Map.of("meterNumber", "1".repeat(33))),
                actor(customer, AccountRole.CUSTOMER)));

        assertEquals(quotesBefore, count("payment_quotes"));
        assertEquals(0, recordingAdapter.inquireCalls.get());
    }

    @Test
    void handlesMissingAdapterRefusalUnavailableAndPersistenceRollbackWithoutQuotes() {
        var customer = insertAccount(AccountRole.CUSTOMER);
        var unrouted = insertCatalogService("AquaCo-" + UUID.randomUUID(), "WATER", true, true);
        var routed = insertMockBillerService(true);
        long quotesBefore = count("payment_quotes");

        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                inquiryService.inquire(new InquiryCommand(unrouted.serviceId(), Map.of("meterNumber", "001")),
                        actor(customer, AccountRole.CUSTOMER)));

        recordingAdapter.nextResult.set(new BillerAdapter.InquiryResult(
                BillerAdapter.InquiryKind.REFUSED, Optional.empty(),
                Optional.of(new BillerAdapter.ProviderEvidence("ev-refused")), "bill-not-payable"));
        assertEquals(new InquiryProblem(InquiryFailure.REFUSED, "bill-not-payable"),
                inquiryService.inquire(new InquiryCommand(routed.serviceId(), Map.of("meterNumber", "001")),
                        actor(customer, AccountRole.CUSTOMER)));

        recordingAdapter.nextResult.set(new BillerAdapter.InquiryResult(
                BillerAdapter.InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(), "provider-unavailable"));
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                inquiryService.inquire(new InquiryCommand(routed.serviceId(), Map.of("meterNumber", "001")),
                        actor(customer, AccountRole.CUSTOMER)));

        recordingAdapter.nextFailure.set(new IllegalArgumentException("invalid provider amount"));
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                inquiryService.inquire(new InquiryCommand(routed.serviceId(), Map.of("meterNumber", "001")),
                        actor(customer, AccountRole.CUSTOMER)));

        // Force FK violation on payer_account_id in a direct persistence call to verify rollback.
        var persistence = context.getBean(com.paylink.paylink.payments.domain.PaymentQuotePersistence.class);
        assertThrows(DataIntegrityViolationException.class, () -> persistence.persist(
                new com.paylink.paylink.payments.domain.PaymentQuotePersistence.NewQuote(
                        new PaymentUseCases.QuoteId(UUID.randomUUID()),
                        new AccountId(UUID.randomUUID()),
                        routed.serviceId(),
                        routed.billerId(),
                        routed.billerCode(),
                        "ELECTRICITY",
                        Map.of("meterNumber", "001"),
                        egp("350.00"),
                        egp("2.50"),
                        egp("352.50"),
                        CAIRO_DATE,
                        "fee-rule:" + routed.feeRuleId(),
                        "ev-1",
                        TRUNCATED_NOW,
                        TRUNCATED_NOW.plusSeconds(300))));

        assertEquals(quotesBefore, count("payment_quotes"));
        assertEquals(0, countForPayer("payments", customer));
    }

    @Test
    void electroCoV1HttpMockExercisesQuotedRefusedUnavailableAndInquiryTimeout() {
        var customer = insertAccount(AccountRole.CUSTOMER);
        var electroCatalog = ensureElectroCoService();
        var actor = actor(customer, AccountRole.CUSTOMER);
        var command = new InquiryCommand(electroCatalog.serviceId(), Map.of("meterNumber", "0012345678"));
        long quotesBefore = count("payment_quotes");

        HTTP_STATUS.set(200);
        HTTP_BODY.set("""
                {"outcome":"QUOTED","principal":"350.00","reasonCode":"quoted","evidence":{
                  "reference":"ev-http-quote-1","operation":"INQUIRY","correlation":"%s","result":"QUOTED",
                  "operationData":{"providerServiceCode":"ELECTRICITY","meterNumber":"0012345678",
                    "principal":"350.00"}}}
                """.formatted(actor.correlationId().value()));
        var offered = assertInstanceOf(OfferedQuote.class, inquiryService.inquire(command, actor));
        assertEquals(egp("350.00"), offered.principal());
        assertEquals(egp("2.50"), offered.fee());
        assertEquals(egp("352.50"), offered.total());
        assertEquals(quotesBefore + 1, count("payment_quotes"));

        HTTP_STATUS.set(200);
        HTTP_BODY.set("""
                {"outcome":"REFUSED","reasonCode":"meter-not-found","evidence":{
                  "reference":"ev-http-refused-1","operation":"INQUIRY","correlation":"%s","result":"REFUSED",
                  "operationData":{"providerServiceCode":"ELECTRICITY","meterNumber":"0012345678"}}}
                """.formatted(actor.correlationId().value()));
        assertEquals(new InquiryProblem(InquiryFailure.REFUSED, "bill-not-payable"),
                inquiryService.inquire(command, actor));

        HTTP_STATUS.set(503);
        HTTP_BODY.set("{\"reasonCode\":\"provider-unavailable\"}");
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                inquiryService.inquire(command, actor));

        HTTP_CALLS.set(0);
        HTTP_DELAY.set(Duration.ofMillis(700));
        HTTP_STATUS.set(200);
        assertEquals(new InquiryProblem(InquiryFailure.UNAVAILABLE, "provider-unavailable"),
                inquiryService.inquire(command, actor));
        assertEquals(1, HTTP_CALLS.get(), "Inquiry timeout must not retry");
        assertEquals(quotesBefore + 1, count("payment_quotes"));
    }

    @Test
    void configurableQuoteLifetimeOverridesFiveMinuteDefaultInSpringContext() {
        var customer = insertAccount(AccountRole.CUSTOMER);
        var electroCatalog = ensureElectroCoService();
        var actor = actor(customer, AccountRole.CUSTOMER);
        HTTP_STATUS.set(200);
        HTTP_BODY.set("""
                {"outcome":"QUOTED","principal":"350.00","reasonCode":"quoted","evidence":{
                  "reference":"ev-http-quote-2","operation":"INQUIRY","correlation":"%s","result":"QUOTED",
                  "operationData":{"providerServiceCode":"ELECTRICITY","meterNumber":"0012345678",
                    "principal":"350.00"}}}
                """.formatted(actor.correlationId().value()));

        try (var app = new SpringApplicationBuilder(PaylinkApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--paylink.payments.quote-lifetime=PT2M",
                        "--electroco.v1.base-url=http://localhost:" + mockElectroCoServer.getAddress().getPort(),
                        "--electroco.v1.inquiry-timeout=PT2S")) {
            var service = app.getBean(PaymentInquiryService.class);
            var before = Instant.now();
            var offered = assertInstanceOf(OfferedQuote.class, service.inquire(
                    new InquiryCommand(electroCatalog.serviceId(), Map.of("meterNumber", "0012345678")), actor));
            var timestamps = jdbc.queryForMap(
                    "SELECT created_at, expires_at FROM payment_quotes WHERE quote_id = ?",
                    offered.quoteId().value());
            var createdAt = ((java.sql.Timestamp) timestamps.get("created_at")).toInstant();
            var expiresAt = ((java.sql.Timestamp) timestamps.get("expires_at")).toInstant();
            assertFalse(createdAt.isBefore(before.minusSeconds(1)));
            assertEquals(createdAt.plusSeconds(120), expiresAt);
            assertEquals(expiresAt, offered.expiresAt());
        }
    }

    @Test
    void duplicateBillerAdapterBeansFailContextStartup() {
        var failure = assertThrows(BeanCreationException.class, () -> {
            try (var ignored = new SpringApplicationBuilder(PaylinkApplication.class)
                    .web(WebApplicationType.NONE)
                    .initializers(ctx -> ((org.springframework.context.support.GenericApplicationContext) ctx)
                            .registerBean("duplicateElectroCo", BillerAdapter.class,
                                    PaymentInquiryPersistenceIT::duplicateElectroCoAdapter))
                    .run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                            "--spring.datasource.username=" + POSTGRES.getUsername(),
                            "--spring.datasource.password=" + POSTGRES.getPassword())) {
                // startup expected to fail
            }
        });
        assertTrue(hasMessage(failure, "Duplicate BillerAdapter registered for code: ElectroCo"));
    }

    private CatalogFixture ensureElectroCoService() {
        var existing = jdbc.queryForList("SELECT biller_id FROM billers WHERE code = 'ElectroCo'", UUID.class);
        if (!existing.isEmpty()) {
            var billerId = existing.getFirst();
            var serviceId = jdbc.queryForObject(
                    "SELECT service_id FROM biller_services WHERE biller_id = ? "
                            + "AND provider_service_code = 'ELECTRICITY'",
                    UUID.class, billerId);
            var ruleId = jdbc.queryForObject(
                    "SELECT fee_rule_id FROM fee_rules WHERE service_id = ? AND active = true",
                    UUID.class, serviceId);
            return new CatalogFixture(
                    billerId, new ServiceId(serviceId), "ElectroCo", "ELECTRICITY", ruleId);
        }
        return insertCatalogService("ElectroCo", "ELECTRICITY", true, true);
    }

    private CatalogFixture insertMockBillerService(boolean serviceActive) {
        return insertServiceForBiller(ensureMockBillerId(), "ELECTRICITY-" + UUID.randomUUID(), serviceActive);
    }

    private UUID ensureMockBillerId() {
        var existing = jdbc.queryForList("SELECT biller_id FROM billers WHERE code = 'MockBiller'", UUID.class);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        var billerId = UUID.randomUUID();
        jdbc.update("INSERT INTO billers (biller_id, code, display_name, active) VALUES (?, 'MockBiller', 'Mock', true)",
                billerId);
        return billerId;
    }

    private CatalogFixture insertServiceForBiller(UUID billerId, String providerServiceCode, boolean serviceActive) {
        var serviceId = UUID.randomUUID();
        var feeRuleId = UUID.randomUUID();
        var billerCode = jdbc.queryForObject("SELECT code FROM billers WHERE biller_id = ?", String.class, billerId);
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name, active)
                VALUES (?, ?, ?, ?, ?)
                """, serviceId, billerId, providerServiceCode, "Service " + serviceId, serviceActive);
        jdbc.update("""
                INSERT INTO service_input_fields (service_id, field_name, required, max_length)
                VALUES (?, 'meterNumber', true, 32)
                """, serviceId);
        jdbc.update("""
                INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee, active)
                VALUES (?, ?, 'FIXED', 2.50, true)
                """, feeRuleId, serviceId);
        return new CatalogFixture(billerId, new ServiceId(serviceId), billerCode, providerServiceCode, feeRuleId);
    }

    private AccountId insertAccount(AccountRole role) {
        var accountId = UUID.randomUUID();
        jdbc.update("INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, ?, ?)",
                accountId, "+201009" + PHONE_SUFFIX.incrementAndGet(), "Inquiry Fixture", role.name());
        return new AccountId(accountId);
    }

    private CatalogFixture insertCatalogService(String billerCode, String providerServiceCode,
            boolean billerActive, boolean serviceActive) {
        var billerId = UUID.randomUUID();
        var serviceId = UUID.randomUUID();
        var feeRuleId = UUID.randomUUID();
        jdbc.update("INSERT INTO billers (biller_id, code, display_name, active) VALUES (?, ?, ?, ?)",
                billerId, billerCode, billerCode, billerActive);
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name, active)
                VALUES (?, ?, ?, ?, ?)
                """, serviceId, billerId, providerServiceCode, "Service " + serviceId, serviceActive);
        jdbc.update("""
                INSERT INTO service_input_fields (service_id, field_name, required, max_length)
                VALUES (?, 'meterNumber', true, 32)
                """, serviceId);
        jdbc.update("""
                INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee, active)
                VALUES (?, ?, 'FIXED', 2.50, true)
                """, feeRuleId, serviceId);
        return new CatalogFixture(billerId, new ServiceId(serviceId), billerCode, providerServiceCode, feeRuleId);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private long countForPayer(String table, AccountId payer) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE payer_account_id = ?", Long.class, payer.value());
    }

    private static Authenticated actor(AccountId accountId, AccountRole role) {
        return new Authenticated(accountId, role, new CorrelationId(UUID.randomUUID()));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }

    private static boolean hasMessage(Throwable error, String text) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current.getMessage() != null && current.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static void handleHttp(HttpExchange exchange) throws IOException {
        HTTP_CALLS.incrementAndGet();
        var delay = HTTP_DELAY.get();
        if (delay.isPositive()) {
            var latch = new CountDownLatch(1);
            try {
                latch.await(delay.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        var bytes = HTTP_BODY.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(HTTP_STATUS.get(), bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        } catch (IOException ignored) {
            // Expected when client inquiry timeout aborts the connection.
        }
    }

    private record CatalogFixture(
            UUID billerId, ServiceId serviceId, String billerCode, String providerServiceCode, UUID feeRuleId) {
    }

    @TestConfiguration
    static class InquiryTestBeans {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(DEFAULT_NOW);
        }

        @Bean
        RecordingBillerAdapter recordingBillerAdapter() {
            return new RecordingBillerAdapter();
        }
    }

    private static BillerAdapter duplicateElectroCoAdapter() {
        return new BillerAdapter() {
            @Override
            public String code() {
                return "ElectroCo";
            }

            @Override
            public InquiryResult inquire(BillInquiry inquiry) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BillerResult submit(BillerRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public BillerResult inquireStatus(ProviderCorrelation correlation) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Duration paymentSubmissionTimeout() {
                return Duration.ofSeconds(10);
            }

            @Override
            public Duration statusQueryTimeout() {
                return Duration.ofSeconds(5);
            }
        };
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    static final class RecordingBillerAdapter implements BillerAdapter {
        private final AtomicReference<InquiryResult> nextResult = new AtomicReference<>();
        private final AtomicReference<RuntimeException> nextFailure = new AtomicReference<>();
        private final AtomicBoolean txActiveDuringInquire = new AtomicBoolean(false);
        private final AtomicInteger inquireCalls = new AtomicInteger(0);
        private final AtomicInteger submitCalls = new AtomicInteger(0);
        private final AtomicInteger statusCalls = new AtomicInteger(0);

        void reset() {
            nextResult.set(new InquiryResult(InquiryKind.QUOTED, Optional.of(egp("350.00")),
                    Optional.of(new ProviderEvidence("ev-mock-quote-1")), "quoted"));
            nextFailure.set(null);
            txActiveDuringInquire.set(false);
            inquireCalls.set(0);
            submitCalls.set(0);
            statusCalls.set(0);
        }

        @Override
        public String code() {
            return "MockBiller";
        }

        @Override
        public InquiryResult inquire(BillInquiry inquiry) {
            inquireCalls.incrementAndGet();
            txActiveDuringInquire.set(TransactionSynchronizationManager.isActualTransactionActive());
            var failure = nextFailure.getAndSet(null);
            if (failure != null) {
                throw failure;
            }
            return nextResult.get();
        }

        @Override
        public BillerResult submit(BillerRequest request) {
            submitCalls.incrementAndGet();
            throw new UnsupportedOperationException("submit must not be called during inquiry");
        }

        @Override
        public BillerResult inquireStatus(ProviderCorrelation correlation) {
            statusCalls.incrementAndGet();
            throw new UnsupportedOperationException("inquireStatus must not be called during inquiry");
        }

        @Override
        public Duration paymentSubmissionTimeout() {
            return Duration.ofSeconds(10);
        }

        @Override
        public Duration statusQueryTimeout() {
            return Duration.ofSeconds(5);
        }
    }
}
