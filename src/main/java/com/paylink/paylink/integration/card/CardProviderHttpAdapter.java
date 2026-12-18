package com.paylink.paylink.integration.card;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.paylink.paylink.integration.api.CardProviderPort;
import com.paylink.paylink.integration.api.CardProviderPort.CardChargeRequest;
import com.paylink.paylink.integration.api.CardProviderPort.CardProviderResult;
import com.paylink.paylink.integration.api.CardProviderPort.Outcome;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** HTTP adapter for the PayLink-owned card provider protocol. */
@Component
public final class CardProviderHttpAdapter implements CardProviderPort {
    private final URI baseUri;
    private final Duration responseTimeout;
    private final HttpClient client;
    private final ObjectMapper mapper;

    public CardProviderHttpAdapter(
            @Value("${card-provider.base-url:http://localhost:8082}") URI baseUri,
            @Value("${card-provider.connect-timeout:PT2S}") Duration connectTimeout,
            @Value("${card-provider.response-timeout:PT4S}") Duration responseTimeout,
            ObjectMapper mapper) {
        this.baseUri = baseUri;
        this.responseTimeout = positive(responseTimeout);
        this.client = HttpClient.newBuilder().connectTimeout(positive(connectTimeout)).build();
        this.mapper = mapper;
    }

    @Override
    public CardProviderResult charge(CardChargeRequest request) {
        var body = mapper.createObjectNode();
        body.put("merchantReference", request.merchantReference());
        body.put("amount", request.amount().toPlainString());
        body.put("cardReference", request.syntheticCardReference());
        try {
            var json = mapper.writeValueAsString(body);
            var httpRequest = HttpRequest.newBuilder(baseUri.resolve("/v1/charges"))
                    .timeout(responseTimeout)
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", request.merchantReference())
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build();
            var response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 400) {
                return new CardProviderResult(Outcome.DECLINED, null, "invalid-request");
            }
            if (response.statusCode() != 200 && response.statusCode() != 202) {
                return unknown("provider-response-unavailable");
            }
            return parse(response.body());
        } catch (IOException exception) {
            return unknown("provider-outcome-unknown");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return unknown("provider-outcome-unknown");
        } catch (JacksonException | IllegalArgumentException exception) {
            return unknown("invalid-provider-response");
        }
    }

    @Override
    public CardProviderResult lookup(String merchantReference) {
        try {
            var request = HttpRequest.newBuilder(baseUri.resolve("/v1/charges/" + merchantReference))
                    .timeout(responseTimeout).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return new CardProviderResult(Outcome.NOT_FOUND, null, "not-found");
            }
            if (response.statusCode() != 200) {
                return unknown("status-unavailable");
            }
            return parse(response.body());
        } catch (IOException exception) {
            return unknown("status-unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return unknown("status-unavailable");
        } catch (JacksonException | IllegalArgumentException exception) {
            return unknown("invalid-provider-response");
        }
    }

    private CardProviderResult parse(String body) {
        JsonNode json = mapper.readTree(body);
        if (json == null || !json.hasNonNull("outcome")) {
            return unknown("invalid-provider-response");
        }
        var outcome = switch (json.get("outcome").asText()) {
            case "CONFIRMED" -> Outcome.CONFIRMED;
            case "DECLINED" -> Outcome.DECLINED;
            case "UNKNOWN" -> Outcome.UNKNOWN;
            default -> null;
        };
        if (outcome == null) {
            return unknown("invalid-provider-response");
        }
        var transactionReference = json.hasNonNull("providerTransactionReference")
                ? json.get("providerTransactionReference").asText() : null;
        var reason = json.hasNonNull("reasonCode") ? json.get("reasonCode").asText() : null;
        try {
            return new CardProviderResult(outcome, transactionReference, reason);
        } catch (IllegalArgumentException exception) {
            return unknown("invalid-provider-response");
        }
    }

    private static Duration positive(Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("Card provider timeouts must be positive");
        }
        return value;
    }

    private static CardProviderResult unknown(String reason) {
        return new CardProviderResult(Outcome.UNKNOWN, null, reason);
    }
}
