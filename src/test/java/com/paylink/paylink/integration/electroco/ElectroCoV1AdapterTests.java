package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ElectroCoV1AdapterTests {
    private static final String SERVICE = "electricity";
    private static final String METER = "0012345678";
    private static final String PRINCIPAL = "100.00";
    private static final String TRACE = "00000000-0000-0000-0000-000000000001";
    private static final ProviderCorrelation CORRELATION = new ProviderCorrelation("payment-0001");
    private static final String QUOTE_REFERENCE = "ev-quote-1";
    private HttpServer server;
    private AtomicReference<String> responseBody;
    private AtomicReference<String> observedRequest;
    private AtomicReference<String> observedPath;
    private AtomicReference<Integer> responseStatus;
    private ElectroCoV1Adapter adapter;

    @BeforeEach
    void startHttpServer() throws IOException {
        responseBody = new AtomicReference<>("{}");
        observedRequest = new AtomicReference<>("");
        observedPath = new AtomicReference<>("");
        responseStatus = new AtomicReference<>(200);
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", this::respond);
        server.start();
        adapter = new ElectroCoV1Adapter(serverUri(), Duration.ofSeconds(10), Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                new ObjectMapper());
    }

    @AfterEach
    void stopHttpServer() {
        server.stop(0);
    }

    @Test
    void mapsInquiryQuoteWithValidatedEvidence() {
        responseBody.set(quoteResponse());

        var result = adapter.inquire(inquiry());

        assertEquals("QUOTED", result.kind().name());
        assertEquals(new BigDecimal(PRINCIPAL), result.principal().orElseThrow().amount());
        assertEquals(Optional.of(new ProviderEvidence(QUOTE_REFERENCE)), result.evidence());
        assertEquals("/v1/inquiries", observedPath.get());
        assertTrue(observedRequest.get().contains("\"traceId\":\"" + TRACE + "\""));
    }

    @Test
    void mapsInquiryRefusalAndUnavailable() {
        responseBody.set(inquiryRefusedResponse());
        assertEquals("REFUSED", adapter.inquire(inquiry()).kind().name());

        responseStatus.set(503);
        responseBody.set("{\"reasonCode\":\"provider-unavailable\"}");
        assertEquals("UNAVAILABLE", adapter.inquire(inquiry()).kind().name());
    }

    @Test
    void mapsAllPaymentOutcomesAndPreservesCorrelation() {
        for (var kind : ResultKind.values()) {
            responseBody.set(paymentResponse(kind.name(), CORRELATION.value(), true));
            var result = adapter.submit(paymentRequest());
            assertEquals(kind, result.kind());
            assertEquals(CORRELATION, result.correlation());
        }
        assertEquals("/v1/payments", observedPath.get());
    }

    @Test
    void rejectsCorrelationAndEvidenceMismatchesAsUncertain() {
        responseBody.set(paymentResponse("CONFIRMED", "other-payment", true));
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());

        responseBody.set(paymentResponse("CONFIRMED", CORRELATION.value(), false));
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());
    }

    @Test
    void pendingWithoutProofIsOnlyValidAsAnInconclusiveStatus() {
        responseBody.set(paymentResponse("PENDING", CORRELATION.value(), false));
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());
        assertEquals(ResultKind.PENDING, adapter.inquireStatus(CORRELATION).kind());
    }

    @Test
    void statusInquiryUsesTheExistingCorrelationAndMapsPending() {
        responseBody.set(paymentResponse("PENDING", CORRELATION.value(), true));

        var result = adapter.inquireStatus(CORRELATION);

        assertEquals(ResultKind.PENDING, result.kind());
        assertEquals(CORRELATION, result.correlation());
        assertEquals("/v1/payments/" + CORRELATION.value(), observedPath.get());
    }

    @Test
    void unknownStatusCorrelationIsUncertainRatherThanDefinitiveFailure() {
        responseStatus.set(404);
        responseBody.set("{\"reasonCode\":\"status-not-found\"}");

        var result = adapter.inquireStatus(CORRELATION);

        assertEquals(ResultKind.UNCERTAIN, result.kind());
        assertEquals(CORRELATION, result.correlation());
        assertEquals("/v1/payments/" + CORRELATION.value(), observedPath.get());
    }

    @Test
    void hangingStatusInquiryTimesOutAsUncertainWithoutRedispatch() {
        var accepted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var paymentSubmissions = new AtomicInteger();
        server.removeContext("/");
        server.createContext("/", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                observedPath.set(exchange.getRequestURI().getPath());
                accepted.countDown();
                try {
                    release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            } else {
                paymentSubmissions.incrementAndGet();
                write(exchange, 200, paymentResponse("CONFIRMED", CORRELATION.value(), true));
            }
        });
        var configuredTimeout = Duration.ofMillis(200);
        var submitTimeout = Duration.ofSeconds(10);
        adapter = new ElectroCoV1Adapter(serverUri(), submitTimeout, Duration.ofSeconds(5), configuredTimeout,
                new ObjectMapper());
        var start = System.nanoTime();

        try {
            var result = assertTimeoutPreemptively(Duration.ofSeconds(2),
                    () -> adapter.inquireStatus(CORRELATION));
            var elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertTrue(accepted.await(1, TimeUnit.SECONDS));
            assertTrue(elapsed.compareTo(configuredTimeout.plusSeconds(1)) < 0);
            assertEquals(ResultKind.UNCERTAIN, result.kind());
            assertEquals(CORRELATION, result.correlation());
            assertEquals("/v1/payments/" + CORRELATION.value(), observedPath.get());
            assertEquals(0, paymentSubmissions.get());
            assertEquals(submitTimeout, adapter.paymentSubmissionTimeout());
            assertEquals(configuredTimeout, adapter.statusQueryTimeout());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        } finally {
            release.countDown();
        }
    }

    @Test
    void rejectsNonPositiveConfiguredTimeouts() {
        assertThrows(IllegalArgumentException.class,
                () -> new ElectroCoV1Adapter(serverUri(), Duration.ZERO, Duration.ofSeconds(5),
                        Duration.ofSeconds(5), new ObjectMapper()));
        assertThrows(IllegalArgumentException.class,
                () -> new ElectroCoV1Adapter(serverUri(), Duration.ofSeconds(1), Duration.ofSeconds(-1),
                        Duration.ofSeconds(5), new ObjectMapper()));
        assertThrows(IllegalArgumentException.class,
                () -> new ElectroCoV1Adapter(serverUri(), Duration.ofSeconds(10), Duration.ofSeconds(5),
                        Duration.ZERO, new ObjectMapper()));
    }

    @Test
    void inquiryTimeoutDoesNotRetryOrSubmitPayment() throws Exception {
        var acceptedInquiry = new CountDownLatch(1);
        var retriedInquiry = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var inquiryRequests = new AtomicInteger();
        var paymentSubmissionRequests = new AtomicInteger();
        var unexpectedRequest = new AtomicReference<String>();
        server.removeContext("/");
        server.createContext("/", exchange -> {
            var method = exchange.getRequestMethod();
            var path = exchange.getRequestURI().getPath();
            if ("POST".equals(method) && "/v1/inquiries".equals(path)) {
                if (inquiryRequests.incrementAndGet() > 1) {
                    retriedInquiry.countDown();
                }
                acceptedInquiry.countDown();
                try {
                    release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            } else if ("POST".equals(method) && "/v1/payments".equals(path)) {
                paymentSubmissionRequests.incrementAndGet();
                exchange.close();
            } else {
                unexpectedRequest.set(method + " " + path);
                exchange.close();
            }
        });
        var timeout = Duration.ofMillis(200);
        adapter = new ElectroCoV1Adapter(serverUri(), Duration.ofSeconds(10), timeout, Duration.ofSeconds(5),
                new ObjectMapper());

        try {
            var result = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> adapter.inquire(inquiry()));

            assertTrue(acceptedInquiry.await(1, TimeUnit.SECONDS));
            assertFalse(retriedInquiry.await(300, TimeUnit.MILLISECONDS), "Inquiry must not be retried");
            assertEquals(1, inquiryRequests.get());
            assertEquals("UNAVAILABLE", result.kind().name());
            assertEquals(0, paymentSubmissionRequests.get());
            assertNull(unexpectedRequest.get(), "Unexpected provider request");
        } finally {
            release.countDown();
        }
    }

    @Test
    void malformedJsonAndHttpErrorsDoNotBecomeDefinitiveFailures() {
        responseBody.set("{");
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());

        responseStatus.set(503);
        responseBody.set("{}");
        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());
    }

    @Test
    void connectionFailureIsUncertainForSubmit() throws IOException {
        var unused = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        var port = unused.getAddress().getPort();
        unused.stop(0);
        adapter = new ElectroCoV1Adapter(URI.create("http://localhost:" + port), Duration.ofSeconds(2),
                Duration.ofSeconds(5), Duration.ofSeconds(5), new ObjectMapper());

        assertEquals(ResultKind.UNCERTAIN, adapter.submit(paymentRequest()).kind());
    }

    @Test
    void acceptedPaymentTakingTwelveSecondsIsUncertainAtTenSecondsThenQueryable() throws Exception {
        var accepted = new CountDownLatch(1);
        var statusResult = paymentResponse("CONFIRMED", CORRELATION.value(), true);
        server.removeContext("/");
        server.createContext("/", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                observedRequest.set(new String(exchange.getRequestBody().readAllBytes()));
                accepted.countDown();
                sleep(Duration.ofSeconds(12));
                write(exchange, 200, paymentResponse("CONFIRMED", CORRELATION.value(), true));
            } else {
                write(exchange, 200, statusResult);
            }
        });
        var start = System.nanoTime();

        var result = adapter.submit(paymentRequest());

        assertTrue(accepted.await(1, TimeUnit.SECONDS));
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) >= 0);
        assertEquals(ResultKind.UNCERTAIN, result.kind());
        assertEquals(CORRELATION, result.correlation());
        var status = adapter.inquireStatus(CORRELATION);
        assertEquals(ResultKind.CONFIRMED, status.kind());
        assertEquals(CORRELATION, status.correlation());
    }

    private void respond(HttpExchange exchange) throws IOException {
        if ("POST".equals(exchange.getRequestMethod())) {
            observedRequest.set(new String(exchange.getRequestBody().readAllBytes()));
        }
        observedPath.set(exchange.getRequestURI().getPath());
        write(exchange, responseStatus.get(), responseBody.get());
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        } catch (IOException ignored) {
            // A timeout test intentionally closes the client connection before the mock responds.
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private URI serverUri() {
        return URI.create("http://localhost:" + server.getAddress().getPort());
    }

    private static BillInquiry inquiry() {
        return new BillInquiry(SERVICE, Map.of("meterNumber", METER), new CorrelationId(UUID.fromString(TRACE)));
    }

    private static BillerRequest paymentRequest() {
        return new BillerRequest(CORRELATION, SERVICE, Map.of("meterNumber", METER), egp(PRINCIPAL),
                new ProviderEvidence(QUOTE_REFERENCE));
    }

    private static String quoteResponse() {
        return """
                {"outcome":"QUOTED","principal":"100.00","reasonCode":"quoted","evidence":{
                  "reference":"ev-quote-1","operation":"INQUIRY","correlation":"%s","result":"QUOTED",
                  "operationData":{"providerServiceCode":"electricity","meterNumber":"0012345678",
                    "principal":"100.00"}}}
                """.formatted(TRACE);
    }

    private static String inquiryRefusedResponse() {
        return """
                {"outcome":"REFUSED","reasonCode":"meter-not-found","evidence":{
                  "reference":"ev-refused-1","operation":"INQUIRY","correlation":"%s","result":"REFUSED",
                  "operationData":{"providerServiceCode":"electricity","meterNumber":"0012345678"}}}
                """.formatted(TRACE);
    }

    private static String paymentResponse(String outcome, String correlation, boolean matchingEvidence) {
        var evidenceCorrelation = matchingEvidence ? correlation : "other-payment";
        var hasEvidence = "CONFIRMED".equals(outcome) || "DEFINITIVELY_FAILED".equals(outcome)
                || ("PENDING".equals(outcome) && matchingEvidence);
        var evidenceJson = hasEvidence ? "\"evidence\":{\"reference\":\"ev-payment-1\","
                + "\"operation\":\"PAYMENT\",\"correlation\":\"" + evidenceCorrelation + "\","
                + "\"result\":\"" + outcome + "\",\"operationData\":" + paymentData() + "}," : "";
        var receipt = "CONFIRMED".equals(outcome) ? "\"receiptReference\":\"receipt-1\"," : "";
        return "{\"outcome\":\"" + outcome + "\",\"correlation\":\"" + correlation
                + "\",\"reasonCode\":\"" + outcome.toLowerCase().replace('_', '-') + "\","
                + receipt + evidenceJson + "\"operationData\":" + paymentData() + "}";
    }

    private static String paymentData() {
        return "{\"providerServiceCode\":\"electricity\",\"meterNumber\":\"0012345678\","
                + "\"principal\":\"100.00\",\"quotedEvidenceReference\":\"ev-quote-1\"}";
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }
}
