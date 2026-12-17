package com.paylink.paylink.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryKind;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.integration.aquaco.AquaCoAdapter;
import com.paylink.paylink.integration.topupnet.TopUpNetAdapter;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class MockProviderAdapterTests {
    private static final String TRACE = "00000000-0000-0000-0000-000000000001";
    private static final Map<String, String> FIELDS = Map.of("id", "A&B");
    private static final BillInquiry INQUIRY =
            new BillInquiry("svc", FIELDS, new CorrelationId(UUID.fromString(TRACE)));
    private static final ProviderCorrelation ID = new ProviderCorrelation("p-1");
    private static final Duration PAYMENT = Duration.ofSeconds(10);
    private static final Duration INQUIRY_TIME = Duration.ofSeconds(5);
    private static final String XML = """
            <a:%1$s xmlns:a="urn:paylink:mock:aquaco:v1"><a:Status>%2$s</a:Status>
            <a:ReasonCode>%3$s</a:ReasonCode><a:Correlation>%4$s</a:Correlation><a:ServiceCode>svc</a:ServiceCode>
            <a:SubscriberFields><a:Field name="id">A&amp;B</a:Field></a:SubscriberFields>%5$s
            <a:EvidenceReference>%6$s</a:EvidenceReference></a:%1$s>
            """;
    private static final String AMOUNT = "<a:Principal currency=\"EGP\">100.01</a:Principal>";
    private static final String ACCEPTED = "284af0863cf061e8f0c959f6d545c60bb632eb6284e9aabf5edae47fa30d2c79";
    private static final String SUCCESS = "eb461658605ea01954ccf06eeed662dec88d562a033fd99ef8e0c33c3e1e576f";
    private final AtomicInteger calls = new AtomicInteger();
    private final CountDownLatch block = new CountDownLatch(1);
    private HttpServer server;
    private URI uri;
    private AquaCoAdapter aqua;
    private TopUpNetAdapter top;
    private volatile String reply = "";
    private volatile String request;
    private volatile String body;
    private volatile int code = 200;
    private volatile boolean delayed;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                request = exchange.getRequestMethod() + " " + exchange.getRequestURI();
                body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (delayed) {
                    block.await(5, TimeUnit.SECONDS);
                }
                exchange.getResponseHeaders().set("Content-Type", exchange.getRequestHeaders().getFirst("Accept"));
                byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        aqua = new AquaCoAdapter(uri, PAYMENT, INQUIRY_TIME);
        top = new TopUpNetAdapter(uri, PAYMENT, INQUIRY_TIME);
    }

    @Test
    void recoveryBoundsTrackConfiguredSubmissionAndStatusTimeouts() {
        var water = new AquaCoAdapter(uri, INQUIRY_TIME, PAYMENT);
        assertEquals(INQUIRY_TIME, water.paymentSubmissionTimeout());
        assertEquals(INQUIRY_TIME, water.statusQueryTimeout());
        assertEquals(PAYMENT, top.paymentSubmissionTimeout());
        assertEquals(PAYMENT, top.statusQueryTimeout());
    }

    @AfterEach
    void stop() {
        block.countDown();
        server.stop(0);
    }

    private BillerRequest payment(String prefix) {
        return new BillerRequest(ID, "svc", FIELDS, new Money(new BigDecimal("100.01"), Currency.getInstance("EGP")),
                new ProviderEvidence(prefix + "-q-" + "a".repeat(64)));
    }

    private String quote() {
        return XML.formatted("InquiryResponse", "QUOTED", "quoted", TRACE, AMOUNT,
                "aq-q-71d391d345dbe550738f4afa778633d7891b32284686d31f23428b70bbee233c");
    }

    private String water(String root, boolean refused) {
        String details = AMOUNT + "<a:QuotedEvidenceReference>aq-q-" + "a".repeat(64)
                + "</a:QuotedEvidenceReference><a:ProviderReference>aq-p-1</a:ProviderReference>";
        return XML.formatted(root, refused ? "REJECTED" : "CONFIRMED", refused ? "amount-exceeds-bill" : "confirmed",
                "p-1", details, refused ? "aq-p-765f3149f23ad19636a28002eee617e9cd3f5d78865a0bc1317d557e49b67b08"
                        : "aq-p-bc815d8df6e59f2a7327eb56d95043c9b16e653f87a786e4447af0b60878eacd");
    }

    @Test
    void waterQuotesEscapeFieldsAndHandleRefusal() {
        reply = quote().replace("a:", "w:").replace("xmlns:a=", "xmlns:w=");
        assertEquals(payment("aq").principal(), aqua.inquire(INQUIRY).principal().orElseThrow());
        assertEquals("POST /v1/inquiries", request);
        assertTrue(body.contains("A&amp;B"));
        reply = XML.formatted("InquiryResponse", "REFUSED", "subscriber-not-found", TRACE, "",
                "aq-q-8fad61d3c68c8be0a7f742664384e2022d0e68b4524eda9016f794b3e7ffe15c");
        assertEquals(InquiryKind.REFUSED, aqua.inquire(INQUIRY).kind());
    }

    @Test
    void waterConfirmationAndOverBillRejectionAreStableOnLookup() {
        for (boolean rejected : List.of(true, false)) {
            reply = water("PaymentResponse", rejected);
            var result = aqua.submit(payment("aq"));
            assertEquals(rejected ? ResultKind.DEFINITIVELY_FAILED : ResultKind.CONFIRMED, result.kind());
            assertTrue(result.receiptReference().isEmpty());
            assertEquals("POST /v1/payments", request);
            reply = water("StatusResponse", rejected);
            assertEquals(result, aqua.inquireStatus(ID));
            assertEquals("GET /v1/payments/p-1", request);
        }
    }

    @Test
    void waterParserRejectsDtdExternalEntitiesAndUnsupportedShapes() {
        String dtd = "<!DOCTYPE x [<!ENTITY x SYSTEM 'http://127.0.0.1:" + uri.getPort() + "/external'>]>";
        for (var broken : List.of("<", "<!DOCTYPE x>" + quote(), dtd + quote().replace("A&amp;B", "&x;"),
                quote().replace("aquaco:v1", "other"), quote().replace("100.01", "100.001"),
                quote().replace("100.01", "0"), quote().replace("EGP", "USD"), quote().replace(AMOUNT, ""),
                quote().replace(TRACE, "wrong"), quote().replace("quoted", "<hidden>quoted</hidden>"),
                quote().replace(AMOUNT, AMOUNT + AMOUNT), quote().replace("aq-q-", "wrong-"))) {
            reply = broken;
            assertEquals(InquiryKind.UNAVAILABLE, aqua.inquire(INQUIRY).kind());
        }
        assertEquals(12, calls.get());
    }

    @Test
    void waterRejectsMismatchedOperationAndUnknownErrors() {
        var valid = water("PaymentResponse", true);
        for (var broken : List.of(valid.replace("p-1", "p-2"), valid.replace("aq-p-1", "aq-p-9"),
                valid.replace("amount-exceeds-bill", "other"), valid.replace("REJECTED", "OTHER"),
                valid.replace("100.01", "100.02"), valid.replace("aq-q-", "bad-"), valid.replace("aq-p-7", "aq-p-0"),
                valid.replace("A&amp;B", "other"), valid.replace("EGP", "USD"), "<broken")) {
            reply = broken;
            assertEquals(ResultKind.UNCERTAIN, aqua.submit(payment("aq")).kind());
            reply = broken.replace("PaymentResponse", "StatusResponse");
            assertEquals(ResultKind.UNCERTAIN, aqua.inquireStatus(ID).kind());
        }
    }

    private String mobile(String outcome, String hash) {
        return """
                {"providerServiceCode":"svc","subscriberFields":{"id":"A&B"},"correlation":"p-1",
                "principal":"100.01","currency":"EGP","providerTransactionReference":"tn-p-1",
                "quotedEvidenceReference":"tn-q-%s","outcome":"%s","evidenceReference":"tn-p-%s"}
                """.formatted("a".repeat(64), outcome, hash);
    }

    @Test
    void mobileInquiryAndRefusal() {
        var template = """
                {"traceId":"%s","providerServiceCode":"svc","subscriberFields":{"id":"A&B"},
                "outcome":"%s","evidenceReference":"tn-q-%s"%s}
                """;
        reply = template.formatted(TRACE, "quoted", "a1cfc0e1ddb3fb7e3f0d5caf5ce207364660d8be6b298aa1ff2dd51e93c81513",
                ",\"principal\":\"100.01\",\"currency\":\"EGP\"");
        assertEquals(payment("tn").principal(), top.inquire(INQUIRY).principal().orElseThrow());
        reply = reply.replace(TRACE, "another");
        assertEquals(InquiryKind.UNAVAILABLE, top.inquire(INQUIRY).kind());
        reply = template.formatted(TRACE, "refused", "752a89be2a5b9d83c8a02efe20d8128d725a2981814d83a7fef8b8a4bb831adc",
                "");
        assertEquals(InquiryKind.REFUSED, top.inquire(INQUIRY).kind());
    }

    @Test
    void asynchronousAcceptanceThenPendingAndFinalStatuses() {
        code = 202;
        reply = mobile("accepted", ACCEPTED);
        var result = top.submit(payment("tn"));
        assertEquals(ResultKind.PENDING, result.kind());
        assertTrue(result.evidence().isPresent());
        assertTrue(result.receiptReference().isEmpty());
        assertEquals("POST /v1/payments", request);
        reply = mobile("success", SUCCESS);
        assertEquals(ResultKind.UNCERTAIN, top.submit(payment("tn")).kind());
        code = 200;
        assertEquals(ResultKind.CONFIRMED, top.inquireStatus(ID).kind());
        assertEquals("GET /v1/payments/p-1", request);
        reply = mobile("pending", "68fcf4166b3ac14935c0b94de1753771ee7f556a3a187adf7967ea26d2fb8967");
        assertEquals(ResultKind.PENDING, top.inquireStatus(ID).kind());
        reply = mobile("failed", "c66c8d7c86e7cfeb8f5ba6e8f45c520323694b1dc4a4b6e33974c618eb28abd4");
        assertEquals(ResultKind.DEFINITIVELY_FAILED, top.inquireStatus(ID).kind());
    }

    @Test
    void mobileRejectsMalformedMismatchedOrAmbiguousEvidence() {
        String valid = mobile("success", SUCCESS);
        for (var broken : List.of(valid + "{}", valid.replace("success", "other"), valid.replace("EGP", "USD"),
                valid.replace("100.01", "101.00"), valid.replace("tn-p-1", "other"), valid.replace("p-1", "p-2"),
                valid.replace(SUCCESS, ACCEPTED), valid.replace("evidenceReference", "unknown"), "{",
                valid.replace("\"p-1\"", "1"), valid.replace("100.01", "100.011"),
                valid.replace("{\"provider", "{\"outcome\":\"failed\",\"provider"))) {
            reply = broken;
            code = 200;
            assertEquals(ResultKind.UNCERTAIN, top.inquireStatus(ID).kind());
            reply = broken.replace("success", "accepted").replace(SUCCESS, ACCEPTED);
            code = 202;
            if (!reply.equals(mobile("accepted", ACCEPTED))) {
                assertEquals(ResultKind.UNCERTAIN, top.submit(payment("tn")).kind());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 409, 503})
    void transportStatusIsNeverDefinitive(int status) {
        code = status;
        ambiguous(aqua, "aq");
        ambiguous(top, "tn");
        assertEquals(6, calls.get());
    }

    @Test
    void connectionFailureIsAmbiguous() {
        server.stop(0);
        ambiguous(aqua, "aq");
        ambiguous(top, "tn");
    }

    private void ambiguous(BillerAdapter adapter, String prefix) {
        assertEquals(InquiryKind.UNAVAILABLE, adapter.inquire(INQUIRY).kind());
        var result = adapter.submit(payment(prefix));
        assertEquals(ID, result.correlation());
        assertEquals(ResultKind.UNCERTAIN, result.kind());
        assertEquals(ResultKind.UNCERTAIN, adapter.inquireStatus(ID).kind());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void paymentDeadlineDoesNotRedispatch(boolean water) {
        delayed = true;
        Duration deadline = Duration.ofMillis(300);
        BillerAdapter adapter = water ? new AquaCoAdapter(uri, deadline, deadline)
                : new TopUpNetAdapter(uri, deadline, deadline);
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(payment(water ? "aq" : "tn")).kind());
        assertEquals(1, calls.get());
    }

    @Test
    void oversizedResponsesCannotBeDefinitive() {
        reply = water("PaymentResponse", false) + " ".repeat(65536);
        assertEquals(ResultKind.UNCERTAIN, aqua.submit(payment("aq")).kind());
        reply = mobile("success", SUCCESS) + " ".repeat(65536);
        assertEquals(ResultKind.UNCERTAIN, top.inquireStatus(ID).kind());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void inquiryDeadlinesAreNonDefinitive(boolean water) {
        delayed = true;
        Duration deadline = Duration.ofMillis(300);
        BillerAdapter adapter = water ? new AquaCoAdapter(uri, deadline, deadline)
                : new TopUpNetAdapter(uri, deadline, deadline);
        assertEquals(InquiryKind.UNAVAILABLE, adapter.inquire(INQUIRY).kind());
        assertEquals(ResultKind.UNCERTAIN, adapter.inquireStatus(ID).kind());
    }

    @Test
    void configurationAndTransactionGuards() {
        assertThrows(IllegalArgumentException.class, () -> new AquaCoAdapter(uri, PAYMENT, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new TopUpNetAdapter(uri, Duration.ZERO, INQUIRY_TIME));
        assertThrows(IllegalArgumentException.class,
                () -> new TopUpNetAdapter(URI.create("http://example.org:8083"), PAYMENT, INQUIRY_TIME));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(IllegalStateException.class, () -> aqua.submit(payment("aq")));
            assertThrows(IllegalStateException.class, () -> top.inquireStatus(ID));
            assertEquals(0, calls.get());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
