package com.paylink.paylink.integration.card;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.integration.api.CardProviderPort.CardChargeRequest;
import com.paylink.paylink.integration.api.CardProviderPort.Outcome;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class CardProviderHttpAdapterTests {
    private HttpServer server;
    private AtomicReference<String> responseBody;
    private AtomicReference<String> observedBody;
    private AtomicReference<Integer> responseStatus;
    private CardProviderHttpAdapter adapter;

    @BeforeEach
    void startServer() throws IOException {
        responseBody = new AtomicReference<>("{\"outcome\":\"CONFIRMED\","
                + "\"providerTransactionReference\":\"txn-1\"}");
        observedBody = new AtomicReference<>("");
        responseStatus = new AtomicReference<>(200);
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseStatus.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        adapter = new CardProviderHttpAdapter(serverUri(), Duration.ofSeconds(1), Duration.ofSeconds(1),
                new ObjectMapper());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void serializesStableMerchantReferenceAndSyntheticToken() {
        var result = adapter.charge(charge());
        assertEquals(Outcome.CONFIRMED, result.outcome());
        assertEquals("txn-1", result.providerTransactionReference());
        assertTrue(observedBody.get().contains("\"merchantReference\":\"merchant-1\""));
        assertTrue(observedBody.get().contains("\"cardReference\":\"test_card_1\""));
    }

    @Test
    void mapsDeclineUnknownTimeoutAndMalformedResponsesExplicitly() {
        responseBody.set("{\"outcome\":\"DECLINED\",\"reasonCode\":\"card-declined\"}");
        assertEquals(Outcome.DECLINED, adapter.charge(charge()).outcome());

        responseBody.set("{\"outcome\":\"UNKNOWN\"}");
        assertEquals(Outcome.UNKNOWN, adapter.charge(charge()).outcome());

        responseBody.set("not-json");
        assertEquals(Outcome.UNKNOWN, adapter.charge(charge()).outcome());

        responseStatus.set(503);
        assertEquals(Outcome.UNKNOWN, adapter.charge(charge()).outcome());
    }

    @Test
    void statusLookupUsesTheSameMerchantReferenceAndMapsNotFound() {
        var result = adapter.lookup("merchant-1");
        assertEquals(Outcome.CONFIRMED, result.outcome());
        responseStatus.set(404);
        assertEquals(Outcome.NOT_FOUND, adapter.lookup("merchant-1").outcome());
    }

    @Test
    void timeoutIsUnknownAndNeverAConfirmedDecline() throws IOException {
        server.stop(0);
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(250);
                exchange.sendResponseHeaders(200, 0);
                exchange.close();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        adapter = new CardProviderHttpAdapter(serverUri(), Duration.ofSeconds(1), Duration.ofMillis(40),
                new ObjectMapper());
        assertEquals(Outcome.UNKNOWN, adapter.charge(charge()).outcome());
    }

    private URI serverUri() {
        return URI.create("http://localhost:" + server.getAddress().getPort());
    }

    private static CardChargeRequest charge() {
        return new CardChargeRequest("merchant-1", new BigDecimal("24.50"), "test_card_1");
    }
}
