package com.paylink.paylink.integration.electroco;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Currency;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryKind;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Provisional PayLink mock protocol. Production activation is deliberately gated in adapter selection. */
public final class ElectroCoV2Adapter implements BillerAdapter {
    private static final Currency EGP = Currency.getInstance("EGP");
    private final URI baseUri;
    private final Duration paymentTimeout;
    private final Duration inquiryTimeout;
    private final Duration statusTimeout;
    private final String signingSecret;
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper;

    public ElectroCoV2Adapter(URI baseUri, Duration paymentTimeout, Duration inquiryTimeout,
            Duration statusTimeout, String signingSecret, ObjectMapper objectMapper) {
        if (baseUri == null || signingSecret == null || signingSecret.isBlank() || objectMapper == null) {
            throw new IllegalArgumentException("V2 mock URL, signing secret, and JSON mapper are required");
        }
        this.baseUri = baseUri;
        this.paymentTimeout = positive(paymentTimeout, "payment timeout");
        this.inquiryTimeout = positive(inquiryTimeout, "inquiry timeout");
        this.statusTimeout = positive(statusTimeout, "status timeout");
        this.signingSecret = signingSecret;
        this.objectMapper = objectMapper;
    }

    @Override public Duration paymentSubmissionTimeout() { return paymentTimeout; }
    @Override public Duration statusQueryTimeout() { return statusTimeout; }

    @Override public String code() { return "ElectroCo"; }

    @Override
    public InquiryResult inquire(BillInquiry inquiry) {
        var subscriberId = inquiry.subscriberFields().get("meterNumber");
        if (subscriberId == null || subscriberId.isBlank()) {
            throw new IllegalArgumentException("ElectroCo inquiry requires meterNumber");
        }
        var body = objectMapper.createObjectNode();
        body.put("serviceCode", inquiry.providerServiceCode());
        body.put("subscriberId", subscriberId);
        body.put("requestId", inquiry.traceId().value().toString());
        try {
            var response = send("POST", "/v2/bills/inquiry", body, inquiryTimeout);
            if (response.statusCode() != 200) return unavailable("inquiry-unavailable");
            return mapInquiry(objectMapper.readTree(response.body()), inquiry, subscriberId);
        } catch (IOException exception) {
            return unavailable("provider-unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return unavailable("provider-unavailable");
        } catch (JacksonException | IllegalArgumentException exception) {
            return unavailable("invalid-provider-response");
        }
    }

    @Override
    public BillerResult submit(BillerRequest request) {
        var subscriberId = request.subscriberFields().get("meterNumber");
        if (subscriberId == null || subscriberId.isBlank()) {
            throw new IllegalArgumentException("ElectroCo payment requires meterNumber");
        }
        final long amountPiasters;
        try {
            amountPiasters = ElectroCoV2Money.toPiasters(request.principal());
        } catch (IllegalArgumentException exception) {
            return uncertain(request.correlation(), "invalid-payment-amount");
        }
        var body = objectMapper.createObjectNode();
        body.put("correlationId", request.correlation().value());
        body.put("serviceCode", request.providerServiceCode());
        body.put("subscriberId", subscriberId);
        body.put("amountPiasters", amountPiasters);
        body.put("quoteReference", request.quotedEvidence().reference());
        try {
            var response = send("POST", "/v2/payments", body, paymentTimeout);
            if (response.statusCode() != 200) return uncertain(request.correlation(), "ambiguous-provider-response");
            return mapPayment(objectMapper.readTree(response.body()), request, subscriberId);
        } catch (IOException exception) {
            return uncertain(request.correlation(), "ambiguous-provider-response");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return uncertain(request.correlation(), "ambiguous-provider-response");
        } catch (JacksonException | IllegalArgumentException exception) {
            return uncertain(request.correlation(), "invalid-provider-response");
        }
    }

    @Override
    public BillerResult inquireStatus(ProviderCorrelation correlation) {
        try {
            var response = send("GET", "/v2/payments/" + correlation.value(), null, statusTimeout);
            if (response.statusCode() != 200) return uncertain(correlation, "status-unavailable");
            var body = objectMapper.readTree(response.body());
            if (!correlation.value().equals(text(body, "correlationId"))) {
                return uncertain(correlation, "correlation-mismatch");
            }
            var data = body.path("operationData");
            var operation = new Operation(text(data, "serviceCode"), text(data, "subscriberId"),
                    text(data, "amountPiasters"), text(data, "quoteReference"));
            return mapResult(body, correlation, operation);
        } catch (IOException exception) {
            return uncertain(correlation, "status-unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return uncertain(correlation, "status-unavailable");
        } catch (JacksonException | IllegalArgumentException exception) {
            return uncertain(correlation, "invalid-provider-response");
        }
    }

    private HttpResponse<String> send(String method, String path, ObjectNode body, Duration timeout)
            throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(baseUri.resolve(path)).header("Accept", "application/json")
                .timeout(timeout);
        if (body == null) {
            var signedPath = (method + "\n" + path).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            builder.header("X-ElectroCo-Signature", ElectroCoRequestSigner.sign(signedPath, signingSecret))
                    .method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            // Serialize exactly once. These bytes are both signed and transmitted.
            var bytes = objectMapper.writeValueAsBytes(body);
            builder.header("Content-Type", "application/json")
                    .header("X-ElectroCo-Signature", ElectroCoRequestSigner.sign(bytes, signingSecret))
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(bytes));
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private InquiryResult mapInquiry(JsonNode body, BillInquiry inquiry, String subscriberId) {
        var result = text(body, "result");
        var reason = text(body, "reason");
        var correlation = inquiry.traceId().value().toString();
        if ("UNAVAILABLE".equals(result)) return unavailable(reason);
        if ("REFUSED".equals(result)) {
            var expected = inquiryData(inquiry.providerServiceCode(), subscriberId, null);
            var evidence = evidence(body, "INQUIRY", correlation, result, expected);
            if (evidence.isEmpty()) return unavailable("invalid-provider-evidence");
            return new InquiryResult(InquiryKind.REFUSED, Optional.empty(), evidence, reason);
        }
        if (!"QUOTED".equals(result) || !body.has("amountPiasters")
                || !body.get("amountPiasters").isIntegralNumber()
                || !body.get("amountPiasters").canConvertToLong()) {
            return unavailable("invalid-provider-response");
        }
        var amount = ElectroCoV2Money.fromPiasters(body.get("amountPiasters").longValue());
        if (amount.amount().signum() <= 0) return unavailable("invalid-provider-response");
        var expected = inquiryData(inquiry.providerServiceCode(), subscriberId,
                Long.toString(ElectroCoV2Money.toPiasters(amount)));
        var evidence = evidence(body, "INQUIRY", correlation, result, expected);
        if (evidence.isEmpty()) return unavailable("invalid-provider-evidence");
        return new InquiryResult(InquiryKind.QUOTED, Optional.of(amount), evidence, reason);
    }

    private BillerResult mapPayment(JsonNode body, BillerRequest request, String subscriberId) {
        if (!request.correlation().value().equals(text(body, "correlationId"))) {
            return uncertain(request.correlation(), "correlation-mismatch");
        }
        var operation = new Operation(request.providerServiceCode(), subscriberId,
                Long.toString(ElectroCoV2Money.toPiasters(request.principal())), request.quotedEvidence().reference());
        return mapResult(body, request.correlation(), operation);
    }

    private BillerResult mapResult(JsonNode body, ProviderCorrelation correlation, Operation operation) {
        var result = text(body, "result");
        final ResultKind kind;
        try {
            kind = ResultKind.valueOf(result);
        } catch (IllegalArgumentException exception) {
            return uncertain(correlation, "unknown-provider-status");
        }
        var expected = paymentData(operation);
        var evidence = evidence(body, "PAYMENT", correlation.value(), result, expected);
        if ((kind == ResultKind.CONFIRMED || kind == ResultKind.DEFINITIVELY_FAILED) && evidence.isEmpty()) {
            return uncertain(correlation, "invalid-provider-evidence");
        }
        if (body.hasNonNull("evidence") && evidence.isEmpty()) {
            return uncertain(correlation, "invalid-provider-evidence");
        }
        var receipt = kind == ResultKind.CONFIRMED && body.hasNonNull("receiptId")
                ? Optional.of(text(body, "receiptId")) : Optional.<String>empty();
        return new BillerResult(correlation, kind, evidence, text(body, "reason"), receipt);
    }

    private Optional<ProviderEvidence> evidence(JsonNode body, String operation, String correlation,
            String result, JsonNode expectedData) {
        var node = body.get("evidence");
        if (node == null || node.isNull()) return Optional.empty();
        if (!operation.equals(text(node, "operation")) || !correlation.equals(text(node, "correlationId"))
                || !result.equals(text(node, "result")) || !expectedData.equals(node.get("operationData"))) {
            return Optional.empty();
        }
        return Optional.of(new ProviderEvidence(text(node, "providerReference")));
    }

    private ObjectNode inquiryData(String service, String subscriber, String amount) {
        var data = objectMapper.createObjectNode();
        data.put("serviceCode", service);
        data.put("subscriberId", subscriber);
        if (amount != null) data.put("amountPiasters", amount);
        return data;
    }

    private ObjectNode paymentData(Operation operation) {
        var data = objectMapper.createObjectNode();
        data.put("serviceCode", operation.serviceCode());
        data.put("subscriberId", operation.subscriberId());
        data.put("amountPiasters", operation.amountPiasters());
        data.put("quoteReference", operation.quoteReference());
        return data;
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Malformed ElectroCo V2 response");
        }
        return value.asText();
    }

    private static Duration positive(Duration duration, String name) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }

    private static InquiryResult unavailable(String reason) {
        return new InquiryResult(InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(), reason);
    }

    private static BillerResult uncertain(ProviderCorrelation correlation, String reason) {
        return new BillerResult(correlation, ResultKind.UNCERTAIN, Optional.empty(), reason, Optional.empty());
    }

    private record Operation(String serviceCode, String subscriberId, String amountPiasters, String quoteReference) { }
}
