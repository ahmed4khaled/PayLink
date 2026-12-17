package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

@SpringBootTest
@ActiveProfiles("provider-mocks")
@AutoConfigureMockMvc
@Testcontainers
class ProviderMocksIT {
    private static final String PATH = "/api/v1/callbacks/topupnet";
    private static final String CALLBACK = """
            {"correlation":"p-1","providerTransactionReference":"tn-p-1","eventId":"tn-event-p-1",
            "outcome":"success","occurredAt":"2026-12-17T12:00:00Z","evidenceReference":"tn-p-%s"}
            """.formatted("a".repeat(64));

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17");
    @Container
    static final GenericContainer<?> WATER = mock("aquaco", 8082);
    @Container
    static final GenericContainer<?> MOBILE = mock("topupnet", 8083)
            .withEnv("TOPUPNET_CALLBACK_DELAY_SECONDS", "0")
            .withEnv("TOPUPNET_MOCK_PRINCIPAL", "100.01");

    private static GenericContainer<?> mock(String name, int port) {
        return new GenericContainer<>("python:3.13-slim")
                .withCopyFileToContainer(MountableFile.forHostPath("mocks/mock_support.py"), "/app/mock_support.py")
                .withCopyFileToContainer(MountableFile.forHostPath("mocks/" + name + "-v1/server.py"),
                        "/app/mock/server.py")
                .withCommand("python", "/app/mock/server.py")
                .withExposedPorts(port).waitingFor(Wait.forHttp("/health"));
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("aquaco.base-url", () -> "http://" + WATER.getHost() + ":" + WATER.getFirstMappedPort());
        registry.add("topupnet.base-url", () -> "http://" + MOBILE.getHost() + ":" + MOBILE.getFirstMappedPort());
    }

    @Autowired
    private BillerAdapterRouter router;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MockMvc mvc;

    @Test
    void routerSelectsRealAdaptersAndExchangesProposedMessages() throws Exception {
        assertEquals("ElectroCo", router.find("ElectroCo").orElseThrow().code());
        var water = router.find("AquaCo").orElseThrow();
        var mobile = router.find("TopUpNet").orElseThrow();
        var bill = request(water, "water", "bill");
        var paid = water.submit(bill);
        assertEquals(ResultKind.CONFIRMED, paid.kind());
        assertEquals(paid, water.inquireStatus(bill.correlation()));
        var excess = new BillerRequest(new ProviderCorrelation("over"), bill.providerServiceCode(),
                bill.subscriberFields(), new Money(new BigDecimal("100.01"), bill.principal().currency()),
                bill.quotedEvidence());
        assertEquals(ResultKind.DEFINITIVELY_FAILED, water.submit(excess).kind());

        var topUp = request(mobile, "mobile", "topup");
        var accepted = mobile.submit(topUp);
        assertEquals(ResultKind.PENDING, accepted.kind());
        assertEquals(accepted, mobile.submit(topUp));
        var finalResult = mobile.inquireStatus(topUp.correlation());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (finalResult.kind() == ResultKind.PENDING && System.nanoTime() < deadline) {
            Thread.sleep(25);
            finalResult = mobile.inquireStatus(topUp.correlation());
        }
        assertEquals(ResultKind.CONFIRMED, finalResult.kind());
        assertEquals(finalResult, mobile.inquireStatus(topUp.correlation()));
        assertEquals(ResultKind.UNCERTAIN, mobile.inquireStatus(new ProviderCorrelation("missing")).kind());
    }

    private BillerRequest request(BillerAdapter adapter, String service, String correlation) {
        var fields = Map.of("id", "A&B<123>", "district", "القاهرة");
        var inquiry = adapter.inquire(new BillInquiry(service, fields, new CorrelationId(UUID.randomUUID())));
        assertEquals(BillerAdapter.InquiryKind.QUOTED, inquiry.kind());
        return new BillerRequest(new ProviderCorrelation(correlation), service, fields,
                inquiry.principal().orElseThrow(), inquiry.evidence().orElseThrow());
    }

    @Test
    void concurrentReceiptsConvergeAndConflictsCannotChangePaymentOrWallet() throws Exception {
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = pool.invokeAll(java.util.Collections.nCopies(2, (java.util.concurrent.Callable<String>) () -> {
                ready.countDown();
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                return mvc.perform(post(PATH).contentType("application/json").content(CALLBACK))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            }));
            assertEquals(java.util.Set.of("{\"disposition\":\"ACCEPTED\"}", "{\"disposition\":\"DUPLICATE\"}"),
                    java.util.Set.of(tasks.get(0).get(), tasks.get(1).get()));
        }
        mvc.perform(post(PATH).contentType("application/json").content(CALLBACK.replace("success", "failed")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.disposition").value("CONFLICT"));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM biller_callback_receipts WHERE provider_code='TopUpNet'
                AND event_id='tn-event-p-1' AND provider_correlation='p-1' AND event_kind='CONFIRMED'
                AND provider_transaction_reference='tn-p-1' AND evidence_reference=?
                AND occurred_at='2026-12-17T12:00:00Z' AND payment_reference IS NULL
                """, Integer.class, "tn-p-" + "a".repeat(64)));
        assertEquals(0, jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM payments) + (SELECT count(*) FROM financial_movements)
                     + (SELECT count(*) FROM payment_status_history)
                """, Integer.class));
    }

    @Test
    void malformedCallbacksFailBeforePersistence() throws Exception {
        String valid = CALLBACK.replace("p-1", "p-2");
        for (String invalid : List.of("{", valid + "{}", valid.replace("success", "accepted"),
                valid.replace("tn-p-2", "tn-other"), valid.replace("event-p-2", "event-other"),
                valid.replace("2026-", "bad-"), valid.replace("2026-", "0000-"), valid.replace("12:00", "24:00"),
                valid.replace("evidenceReference", "other"),
                valid.replace("\"p-2\"", "false"), valid.replace("tn-p-aaa", "xxx"),
                valid.replace("\"outcome\":", "\"outcome\":\"failed\",\"outcome\":"),
                valid.replace("\"p-2\"", "\"\""), " ".repeat(65537) + valid)) {
            mvc.perform(post(PATH).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.disposition").value("INVALID_CALLBACK"));
        }
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM biller_callback_receipts WHERE event_id='tn-event-p-2'", Integer.class));
    }
}
