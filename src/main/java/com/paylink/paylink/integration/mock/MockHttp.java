package com.paylink.paylink.integration.mock;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bounded transport for PROPOSED mock protocols. No redirects or application retries. */
public final class MockHttp {
    private final HttpClient client = HttpClient.newHttpClient();
    private final URI origin;
    private final String mediaType;
    private final Duration inquiry;
    private final Duration payment;

    public MockHttp(URI origin, String host, String mediaType, Duration inquiry, Duration payment) {
        if (!"http".equals(origin.getScheme()) || origin.getHost() == null
                || !Set.of(host, "localhost", "127.0.0.1", "[::1]").contains(origin.getHost())
                || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !Set.of("", "/").contains(origin.getPath()) || origin.getPort() < 1 || origin.getPort() > 65535
                || !inquiry.isPositive() || !payment.isPositive()) {
            throw new IllegalArgumentException("Expected a local mock origin and positive timeouts");
        }
        this.origin = origin;
        this.mediaType = mediaType;
        this.inquiry = inquiry;
        this.payment = payment;
    }

    public Duration paymentTimeout() {
        return payment;
    }

    public String inquiry(String body) throws IOException {
        return send("/v1/inquiries", body, inquiry, 200);
    }

    public String submit(String body, int expectedStatus) throws IOException {
        return send("/v1/payments", body, payment, expectedStatus);
    }

    public String status(String correlation) throws IOException {
        return send("/v1/payments/" + correlation, null, payment, 200);
    }

    private String send(String path, String body, Duration timeout, int expectedStatus) throws IOException {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Provider HTTP requires a transaction-free caller");
        }
        var request = HttpRequest.newBuilder(origin.resolve(path)).timeout(timeout).header("Accept", mediaType);
        if (body != null) {
            request.header("Content-Type", mediaType + "; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
        try {
            var response = client.send(request.build(), BodyHandlers.limiting(BodyHandlers.ofByteArray(), 65536));
            var type = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
            if (response.statusCode() != expectedStatus || !mediaType.equalsIgnoreCase(type)) {
                throw new IOException("Unexpected mock response");
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Provider interrupted", interrupted);
        }
    }
}
