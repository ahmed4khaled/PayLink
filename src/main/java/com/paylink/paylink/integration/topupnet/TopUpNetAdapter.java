package com.paylink.paylink.integration.topupnet;

import static com.paylink.paylink.integration.mock.MockEvidence.require;
import static com.paylink.paylink.integration.topupnet.TopUpNetJson.text;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.mock.MockEvidence;
import com.paylink.paylink.integration.mock.MockHttp;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** PROPOSED PayLink-owned mobile top-up mock. Only a status lookup can return a final payment result. */
@Component
@Profile("provider-mocks & !prod & !production")
public final class TopUpNetAdapter implements BillerAdapter {
    private final MockHttp http;

    public TopUpNetAdapter(@Value("${topupnet.base-url:http://localhost:8083}") URI origin,
            @Value("${topupnet.payment-timeout:PT10S}") Duration payment,
            @Value("${topupnet.inquiry-timeout:PT5S}") Duration inquiry) {
        http = new MockHttp(origin, "topupnet-mock", "application/json", inquiry, payment);
    }

    // PR #49 uses these bounds to validate its dispatch and recovery leases.
    public Duration paymentSubmissionTimeout() {
        return http.paymentTimeout();
    }

    public Duration statusQueryTimeout() {
        return http.paymentTimeout();
    }

    @Override
    public String code() {
        return "TopUpNet";
    }

    @Override
    public InquiryResult inquire(BillInquiry inquiry) {
        String trace = inquiry.traceId().value().toString();
        var request = TopUpNetJson.encode(Map.of("providerServiceCode", inquiry.providerServiceCode(),
                "subscriberFields", inquiry.subscriberFields(), "traceId", trace));
        try {
            var body = TopUpNetJson.parse(http.inquiry(request));
            require(trace.equals(text(body, "traceId"))
                    && inquiry.providerServiceCode().equals(text(body, "providerServiceCode"))
                    && inquiry.subscriberFields().equals(TopUpNetJson.fields(body)));
            var outcome = text(body, "outcome");
            boolean refused = "refused".equals(outcome);
            require((refused || "quoted".equals(outcome)) && body.size() == (refused ? 5 : 7));
            String principal = refused ? "" : text(body, "principal");
            var evidence = MockEvidence.check(text(body, "evidenceReference"), "tn-q-", trace, outcome,
                    inquiry.providerServiceCode(), inquiry.subscriberFields(), principal, "");
            if (refused) {
                return new InquiryResult(InquiryKind.REFUSED, Optional.empty(), Optional.of(evidence), "refused");
            }
            var money = MockEvidence.money(principal, text(body, "currency"));
            return new InquiryResult(InquiryKind.QUOTED, Optional.of(money), Optional.of(evidence), "quoted");
        } catch (IOException | IllegalArgumentException invalid) {
            return new InquiryResult(InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(),
                    "provider-unavailable");
        }
    }

    @Override
    public BillerResult submit(BillerRequest request) {
        var json = TopUpNetJson.encode(Map.of("correlation", request.correlation().value(),
                "providerServiceCode", request.providerServiceCode(), "subscriberFields", request.subscriberFields(),
                "principal", request.principal().amount().toPlainString(), "currency", "EGP",
                "quotedEvidenceReference", request.quotedEvidence().reference()));
        try {
            var body = TopUpNetJson.parse(http.submit(json, 202));
            require("accepted".equals(text(body, "outcome"))
                    && request.providerServiceCode().equals(text(body, "providerServiceCode"))
                    && request.subscriberFields().equals(TopUpNetJson.fields(body))
                    && request.quotedEvidence().reference().equals(text(body, "quotedEvidenceReference"))
                    && request.principal().amount().compareTo(
                            MockEvidence.money(text(body, "principal"), text(body, "currency")).amount()) == 0);
            return result(body, request.correlation(), ResultKind.PENDING);
        } catch (IOException | IllegalArgumentException invalid) {
            return uncertain(request.correlation());
        }
    }

    @Override
    public BillerResult inquireStatus(ProviderCorrelation correlation) {
        try {
            var body = TopUpNetJson.parse(http.status(correlation.value()));
            var kind = switch (text(body, "outcome")) {
                case "pending" -> ResultKind.PENDING;
                case "success" -> ResultKind.CONFIRMED;
                case "failed" -> ResultKind.DEFINITIVELY_FAILED;
                default -> throw new IllegalArgumentException("Unknown TopUpNet status");
            };
            return result(body, correlation, kind);
        } catch (IOException | IllegalArgumentException invalid) {
            return uncertain(correlation);
        }
    }

    private static BillerResult result(JsonNode body, ProviderCorrelation correlation, ResultKind kind) {
        String quote = text(body, "quotedEvidenceReference");
        require(body.size() == 9 && quote.matches("tn-q-[a-f0-9]{64}")
                && correlation.value().equals(text(body, "correlation"))
                && ("tn-" + correlation.value()).equals(text(body, "providerTransactionReference")));
        var outcome = text(body, "outcome");
        var principal = text(body, "principal");
        MockEvidence.money(principal, text(body, "currency"));
        var evidence = MockEvidence.check(text(body, "evidenceReference"), "tn-p-", correlation.value(), outcome,
                text(body, "providerServiceCode"), TopUpNetJson.fields(body), principal, quote);
        return new BillerResult(correlation, kind, Optional.of(evidence), outcome, Optional.empty());
    }

    private static BillerResult uncertain(ProviderCorrelation correlation) {
        return new BillerResult(correlation, ResultKind.UNCERTAIN, Optional.empty(),
                "ambiguous-provider-response", Optional.empty());
    }
}
