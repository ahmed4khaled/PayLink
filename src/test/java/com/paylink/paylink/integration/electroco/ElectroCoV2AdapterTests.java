package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.shared.Money;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ElectroCoV2AdapterTests {
    private static final String SECRET = "test-only-electroco-v2-secret";
    private HttpServer server;
    private ElectroCoV2Adapter adapter;
    private AtomicReference<byte[]> observedBody;
    private AtomicReference<String> observedSignature;

    @BeforeEach
    void startServer() throws IOException {
        observedBody = new AtomicReference<>();
        observedSignature = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            observedBody.set(exchange.getRequestBody().readAllBytes());
            observedSignature.set(exchange.getRequestHeaders().getFirst("X-ElectroCo-Signature"));
            var response = ("{\"correlationId\":\"payment-v2\",\"result\":\"CONFIRMED\","
                    + "\"reason\":\"confirmed\",\"receiptId\":\"receipt-v2\","
                    + "\"operationData\":{\"serviceCode\":\"electricity\","
                    + "\"subscriberId\":\"meter-1\",\"amountPiasters\":\"1234\","
                    + "\"quoteReference\":\"quote-v2\"},\"evidence\":{"
                    + "\"providerReference\":\"provider-v2\",\"operation\":\"PAYMENT\","
                    + "\"correlationId\":\"payment-v2\",\"result\":\"CONFIRMED\","
                    + "\"operationData\":{\"serviceCode\":\"electricity\","
                    + "\"subscriberId\":\"meter-1\",\"amountPiasters\":\"1234\","
                    + "\"quoteReference\":\"quote-v2\"}}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        adapter = new ElectroCoV2Adapter(URI.create("http://localhost:" + server.getAddress().getPort()),
                Duration.ofSeconds(2), Duration.ofSeconds(2), SECRET, new ObjectMapper());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void signsAndTransmitsSameBytesAndMapsConfirmedResponse() {
        var request = new BillerRequest(new ProviderCorrelation("payment-v2"), "electricity",
                Map.of("meterNumber", "meter-1"),
                new Money(new java.math.BigDecimal("12.34"), Currency.getInstance("EGP")),
                new ProviderEvidence("quote-v2"));

        var result = adapter.submit(request);

        assertEquals(ResultKind.CONFIRMED, result.kind());
        assertEquals(request.correlation(), result.correlation());
        assertEquals(Optional.of(new ProviderEvidence("provider-v2")), result.evidence());
        assertTrue(ElectroCoRequestSigner.verify(observedBody.get(), SECRET, observedSignature.get()));
        var json = new ObjectMapper().readTree(observedBody.get());
        assertEquals(1234L, json.get("amountPiasters").longValue());
        assertEquals("meter-1", json.get("subscriberId").asText());
    }
}
