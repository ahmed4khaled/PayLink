package com.paylink.paylink.integration.aquaco;

import static com.paylink.paylink.integration.mock.MockEvidence.require;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.mock.MockEvidence;
import com.paylink.paylink.integration.mock.MockHttp;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** PROPOSED PayLink-owned water mock. Provider references remain internal. */
@Component
@Profile("provider-mocks & !prod & !production")
public final class AquaCoAdapter implements BillerAdapter {
    private final MockHttp http;

    public AquaCoAdapter(@Value("${aquaco.base-url:http://localhost:8082}") URI origin,
            @Value("${aquaco.payment-timeout:PT10S}") Duration payment,
            @Value("${aquaco.inquiry-timeout:PT5S}") Duration inquiry) {
        http = new MockHttp(origin, "aquaco-mock", "application/xml", inquiry, payment);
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
        return "AquaCo";
    }

    @Override
    public InquiryResult inquire(BillInquiry inquiry) {
        try {
            var body = AquaCoXml.parse(http.inquiry(AquaCoXml.inquiryRequest(inquiry)), "InquiryResponse");
            require(inquiry.traceId().value().toString().equals(body.correlation())
                    && inquiry.providerServiceCode().equals(body.service())
                    && inquiry.subscriberFields().equals(body.fields()));
            var evidence = MockEvidence.check(body.evidence(), "aq-q-", body.correlation(), body.status(),
                    body.service(), body.fields(), body.amount(), "");
            if ("REFUSED".equals(body.status()) && "subscriber-not-found".equals(body.reason())) {
                return new InquiryResult(InquiryKind.REFUSED, Optional.empty(), Optional.of(evidence), body.reason());
            }
            require("QUOTED".equals(body.status()) && "quoted".equals(body.reason()));
            return new InquiryResult(InquiryKind.QUOTED, Optional.of(MockEvidence.money(body.amount(), "EGP")),
                    Optional.of(evidence), body.reason());
        } catch (IOException | IllegalArgumentException invalid) {
            return new InquiryResult(InquiryKind.UNAVAILABLE, Optional.empty(), Optional.empty(),
                    "provider-unavailable");
        }
    }

    @Override
    public BillerResult submit(BillerRequest request) {
        try {
            var body = AquaCoXml.parse(http.submit(AquaCoXml.paymentRequest(request), 200), "PaymentResponse");
            require(request.providerServiceCode().equals(body.service())
                    && request.subscriberFields().equals(body.fields())
                    && request.principal().amount().compareTo(MockEvidence.money(body.amount(), "EGP").amount()) == 0
                    && request.quotedEvidence().reference().equals(body.quote()));
            return result(request.correlation(), body);
        } catch (IOException | IllegalArgumentException invalid) {
            return uncertain(request.correlation());
        }
    }

    @Override
    public BillerResult inquireStatus(ProviderCorrelation correlation) {
        try {
            return result(correlation, AquaCoXml.parse(http.status(correlation.value()), "StatusResponse"));
        } catch (IOException | IllegalArgumentException invalid) {
            return uncertain(correlation);
        }
    }

    private static BillerResult result(ProviderCorrelation correlation, AquaCoXml.Response body) {
        require(correlation.value().equals(body.correlation()) && ("aq-" + correlation.value()).equals(body.reference())
                && body.quote().matches("aq-q-[a-f0-9]{64}"));
        var evidence = MockEvidence.check(body.evidence(), "aq-p-", body.correlation(), body.status(),
                body.service(), body.fields(), body.amount(), body.quote());
        var kind = switch (body.status() + "/" + body.reason()) {
            case "CONFIRMED/confirmed" -> ResultKind.CONFIRMED;
            case "REJECTED/amount-exceeds-bill" -> ResultKind.DEFINITIVELY_FAILED;
            default -> throw new IllegalArgumentException("Unknown AquaCo result");
        };
        return new BillerResult(correlation, kind, Optional.of(evidence), body.reason(), Optional.empty());
    }

    private static BillerResult uncertain(ProviderCorrelation correlation) {
        return new BillerResult(correlation, ResultKind.UNCERTAIN, Optional.empty(),
                "ambiguous-provider-response", Optional.empty());
    }
}
