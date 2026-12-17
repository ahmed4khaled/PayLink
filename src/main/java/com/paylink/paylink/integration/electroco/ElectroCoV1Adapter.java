package com.paylink.paylink.integration.electroco;

import java.io.IOException;
import java.math.BigDecimal;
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
import com.paylink.paylink.shared.Money;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** ElectroCo V1 REST/JSON adapter. It returns provider observations and never changes payment state. */
@Component
public final class ElectroCoV1Adapter implements BillerAdapter {
    private static final Currency EGP = Currency.getInstance("EGP");
    private final URI baseUri;
    private final Duration paymentTimeout;
    private final Duration inquiryTimeout;
    private final Duration statusTimeout;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private ElectroCoV2Wire v2;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void configureV2(ElectroCoV2Wire wire) {
        this.v2 = wire;
    }

    public ElectroCoV1Adapter(
            @Value("${electroco.v1.base-url:http://localhost:8081}") URI baseUri,
            @Value("${electroco.v1.payment-timeout:PT10S}") Duration paymentTimeout,
            @Value("${electroco.v1.inquiry-timeout:PT5S}") Duration inquiryTimeout,
            @Value("${electroco.v1.status-timeout:PT5S}") Duration statusTimeout,
            ObjectMapper objectMapper) {
        this.baseUri = baseUri;
        this.paymentTimeout = requirePositiveTimeout(paymentTimeout, "electroco.v1.payment-timeout");
        this.inquiryTimeout = requirePositiveTimeout(inquiryTimeout, "electroco.v1.inquiry-timeout");
        this.statusTimeout = requirePositiveTimeout(statusTimeout, "electroco.v1.status-timeout");
        this.httpClient = HttpClient.newHttpClient();
        this.objectMapper = objectMapper;
    }

    @Override
    public String code() {
        return "ElectroCo";
    }

    @Override
    public Duration paymentSubmissionTimeout() {
        return paymentTimeout;
    }

    @Override
    public Duration statusQueryTimeout() {
        return statusTimeout;
    }

    @Override
    public InquiryResult inquire(BillInquiry inquiry) {
        var meter = inquiry.subscriberFields().get("meterNumber");
        if (meter == null) {
            throw new IllegalArgumentException("ElectroCo inquiry requires meterNumber");
        }
        var request = objectMapper.createObjectNode();
        request.put("providerServiceCode", inquiry.providerServiceCode());
        request.put("meterNumber", meter);
        request.put("traceId", inquiry.traceId().value().toString());
        try {
            var response = send("POST", "/v1/inquiries", request, Optional.of(inquiryTimeout));
            if (response.statusCode() == 503) {
                return unavailable("provider-unavailable");
            }
            if (response.statusCode() != 200) {
                return unavailable("inquiry-http-error");
            }
            return mapInquiry(objectMapper.readTree(response.body()), inquiry, meter);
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
        var meter = request.subscriberFields().get("meterNumber");
        if (meter == null) {
            throw new IllegalArgumentException("ElectroCo payment requires meterNumber");
        }
        var body = objectMapper.createObjectNode();
        body.put("correlation", request.correlation().value());
        body.put("providerServiceCode", request.providerServiceCode());
        body.put("meterNumber", meter);
        body.put("principal", request.principal().amount().toPlainString());
        body.put("quotedEvidenceReference", request.quotedEvidence().reference());
        try {
            var response = send("POST", "/v1/payments", body, Optional.of(paymentTimeout));
            if (response.statusCode() != 200) {
                return uncertain(request.correlation(), "ambiguous-provider-response");
            }
            return mapPayment(objectMapper.readTree(response.body()), request, meter);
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
            var response = send("GET", "/v1/payments/" + correlation.value(), null, Optional.of(statusTimeout));
            if (response.statusCode() != 200) {
                return uncertain(correlation, "status-unavailable");
            }
            return mapStatus(objectMapper.readTree(response.body()), correlation);
        } catch (IOException exception) {
            return uncertain(correlation, "status-unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return uncertain(correlation, "status-unavailable");
        } catch (JacksonException | IllegalArgumentException exception) {
            return uncertain(correlation, "invalid-provider-response");
        }
    }

    record Reply(int statusCode, String body) { }

    private Reply send(String method, String path, ObjectNode body, Optional<Duration> timeout)
            throws IOException, InterruptedException {
        if (v2 != null) {
            return v2.send(httpClient, baseUri, path, body, timeout.orElseThrow());
        }
        var builder = HttpRequest.newBuilder(baseUri.resolve(path))
                .header("Accept", "application/json");
        timeout.ifPresent(builder::timeout);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        }
        var reply = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(reply.statusCode(), reply.body());
    }

    private InquiryResult mapInquiry(JsonNode body, BillInquiry inquiry, String meter) {
        var outcome = text(body, "outcome");
        var reason = text(body, "reasonCode");
        if ("UNAVAILABLE".equals(outcome)) {
            return unavailable(reason);
        }
        var principalNode = body.get("principal");
        if ("QUOTED".equals(outcome)) {
            if (principalNode == null || !principalNode.isTextual()) {
                return unavailable("invalid-provider-response");
            }
            var principal = new Money(new BigDecimal(principalNode.asText()), EGP);
            var expectedData = objectMapper.createObjectNode();
            expectedData.put("providerServiceCode", inquiry.providerServiceCode());
            expectedData.put("meterNumber", meter);
            expectedData.put("principal", principal.amount().toPlainString());
            var evidence = evidence(body, "INQUIRY", inquiry.traceId().value().toString(), outcome, expectedData);
            if (evidence.isEmpty()) {
                return unavailable("invalid-provider-evidence");
            }
            return new InquiryResult(InquiryKind.QUOTED, Optional.of(principal), evidence, reason);
        }
        if ("REFUSED".equals(outcome)) {
            var expectedData = objectMapper.createObjectNode();
            expectedData.put("providerServiceCode", inquiry.providerServiceCode());
            expectedData.put("meterNumber", meter);
            var evidence = evidence(body, "INQUIRY", inquiry.traceId().value().toString(), outcome, expectedData);
            if (evidence.isEmpty()) {
                return unavailable("invalid-provider-evidence");
            }
            return new InquiryResult(InquiryKind.REFUSED, Optional.empty(), evidence, reason);
        }
        return unavailable("invalid-provider-response");
    }

    private BillerResult mapPayment(JsonNode body, BillerRequest request, String meter) {
        var correlation = new ProviderCorrelation(text(body, "correlation"));
        if (!correlation.equals(request.correlation())) {
            return uncertain(request.correlation(), "correlation-mismatch");
        }
        var result = mapBillerResult(body, correlation, request.providerServiceCode(), meter,
                request.principal().amount().toPlainString(), request.quotedEvidence().reference());
        return result.kind() == ResultKind.PENDING && result.evidence().isEmpty()
                ? uncertain(correlation, "invalid-provider-evidence") : result;
    }

    private BillerResult mapStatus(JsonNode body, ProviderCorrelation correlation) {
        var returned = new ProviderCorrelation(text(body, "correlation"));
        if (!returned.equals(correlation)) {
            return uncertain(correlation, "correlation-mismatch");
        }
        var data = body.path("operationData");
        var serviceCode = text(data, "providerServiceCode");
        var meter = text(data, "meterNumber");
        var principal = text(data, "principal");
        var quotedEvidence = text(data, "quotedEvidenceReference");
        return mapBillerResult(body, correlation, serviceCode, meter, principal, quotedEvidence);
    }

    private BillerResult mapBillerResult(JsonNode body, ProviderCorrelation correlation, String serviceCode,
            String meter, String principal, String quotedEvidence) {
        var kind = ResultKind.valueOf(text(body, "outcome"));
        var reason = text(body, "reasonCode");
        var expectedData = objectMapper.createObjectNode();
        expectedData.put("providerServiceCode", serviceCode);
        expectedData.put("meterNumber", meter);
        expectedData.put("principal", principal);
        expectedData.put("quotedEvidenceReference", quotedEvidence);
        var evidence = evidence(body, "PAYMENT", correlation.value(), kind.name(), expectedData);
        if ((kind == ResultKind.CONFIRMED || kind == ResultKind.DEFINITIVELY_FAILED) && evidence.isEmpty()) {
            return uncertain(correlation, "invalid-provider-evidence");
        }
        if (body.hasNonNull("evidence") && evidence.isEmpty()) {
            return uncertain(correlation, "invalid-provider-evidence");
        }
        var receipt = kind == ResultKind.CONFIRMED && body.hasNonNull("receiptReference")
                ? Optional.of(text(body, "receiptReference")) : Optional.<String>empty();
        return new BillerResult(correlation, kind, evidence, reason, receipt);
    }

    private Optional<ProviderEvidence> evidence(JsonNode body, String operation, String correlation,
            String outcome, JsonNode expectedData) {
        var node = body.get("evidence");
        if (node == null || node.isNull()) {
            return Optional.empty();
        }
        if (!operation.equals(text(node, "operation"))
                || !correlation.equals(text(node, "correlation"))
                || !outcome.equals(text(node, "result"))
                || !expectedData.equals(node.get("operationData"))) {
            return Optional.empty();
        }
        return Optional.of(new ProviderEvidence(text(node, "reference")));
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("Invalid provider response");
        }
        return value.asText();
    }

    private static InquiryResult unavailable(String reason) {
        return new InquiryResult(InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(), reason);
    }

    private static BillerResult uncertain(ProviderCorrelation correlation, String reason) {
        return new BillerResult(correlation, ResultKind.UNCERTAIN, Optional.empty(), reason, Optional.empty());
    }

    private static Duration requirePositiveTimeout(Duration timeout, String property) {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
        return timeout;
    }
}
