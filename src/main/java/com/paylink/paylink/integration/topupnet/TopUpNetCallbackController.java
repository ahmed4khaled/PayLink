package com.paylink.paylink.integration.topupnet;

import static com.paylink.paylink.integration.mock.MockEvidence.require;
import static com.paylink.paylink.integration.topupnet.TopUpNetJson.text;
import static com.paylink.paylink.integration.topupnet.TopUpNetMockCallbackAuthenticator.MEDIA_TYPE;
import static com.paylink.paylink.integration.topupnet.TopUpNetMockCallbackAuthenticator.PATH;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Pattern;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.AuthenticatedCallbackPort;
import com.paylink.paylink.integration.mock.MockEvidence;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackKind;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** PROPOSED mock ingress. Only signed terminal evidence reaches Payment. */
@Hidden
@RestController
@Profile("provider-mocks & !prod & !production")
public final class TopUpNetCallbackController {
    private static final Pattern JSON_UTF8 = Pattern.compile("(?i)application/json(?:[ \\t]*;[ \\t]*charset=utf-8)?");
    private final AuthenticatedCallbackPort deliveries;
    private final TopUpNetMockCallbackAuthenticator authenticator;

    public TopUpNetCallbackController(AuthenticatedCallbackPort deliveries,
            @Value("${topupnet.mock-callback-secret:}") String secret,
            @Value("${topupnet.mock-callback-window:PT5M}") Duration window,
            @Value("${topupnet.mock-callback-previous:}") String previous,
            @Value("${topupnet.mock-callback-rotation-start:}") String start,
            @Value("${topupnet.mock-callback-rotation-period:}") String period) {
        this.deliveries = deliveries;
        this.authenticator = new TopUpNetMockCallbackAuthenticator(secret, window, previous, start, period);
    }

    @PostMapping(path = PATH, consumes = MEDIA_TYPE, produces = MEDIA_TYPE)
    public ResponseEntity<Reply> receive(HttpServletRequest request) {
        final CallbackPayload payload;
        try {
            byte[] data = request.getInputStream().readNBytes(65537);
            require(data.length <= 65536);
            String timestamp = singleHeader(request, TopUpNetMockCallbackAuthenticator.TIMESTAMP_HEADER);
            String deliveryId = singleHeader(request, TopUpNetMockCallbackAuthenticator.DELIVERY_ID_HEADER);
            String signature = singleHeader(request, TopUpNetMockCallbackAuthenticator.SIGNATURE_HEADER);
            String contentType = singleHeader(request, "Content-Type");
            if (!"POST".equals(request.getMethod()) || !PATH.equals(request.getRequestURI())
                    || request.getQueryString() != null || request.getHeader("Content-Encoding") != null
                    || contentType == null || !JSON_UTF8.matcher(contentType).matches()
                    || !authenticator.authentic(timestamp, deliveryId, signature, data,
                            Instant.now().getEpochSecond())) {
                return ResponseEntity.status(401).body(new Reply("UNAUTHENTICATED"));
            }
            payload = parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString(), deliveryId);
        } catch (IllegalArgumentException | DateTimeParseException | IOException invalid) {
            return ResponseEntity.badRequest().body(new Reply("INVALID_CALLBACK"));
        }
        var disposition = deliveries.deliver(payload, requestData -> {
            try {
                MockEvidence.check(payload.evidence().orElseThrow().reference(), "tn-p-",
                        requestData.correlation().value(), payload.reasonCode(), requestData.providerServiceCode(),
                        requestData.subscriberFields(), requestData.principal().amount().toPlainString(),
                        requestData.quotedEvidence().reference());
                return true;
            } catch (IllegalArgumentException mismatch) {
                return false;
            }
        });
        LoggerFactory.getLogger(getClass()).info("Authenticated mock TopUpNet receipt disposition={}", disposition);
        return ResponseEntity.status(disposition == CallbackDisposition.CONFLICT ? 409 : 200)
                .body(new Reply(disposition.name()));
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        var headers = request.getHeaders(name);
        String value = headers.hasMoreElements() ? headers.nextElement() : null;
        return headers.hasMoreElements() ? null : value;
    }

    private static CallbackPayload parse(String json, String deliveryId) {
        var body = TopUpNetJson.parse(json);
        var correlation = new ProviderCorrelation(text(body, "correlation"));
        var event = text(body, "eventId");
        var transaction = text(body, "providerTransactionReference");
        var reference = text(body, "evidenceReference");
        require(body.size() == 6 && deliveryId.equals(event) && ("tn-event-" + correlation.value()).equals(event)
                && ("tn-" + correlation.value()).equals(transaction) && reference.matches("tn-p-[a-f0-9]{64}"));
        var outcome = text(body, "outcome");
        var kind = switch (outcome) {
            case "success" -> CallbackKind.CONFIRMED;
            case "failed" -> CallbackKind.DEFINITIVELY_FAILED;
            default -> throw new IllegalArgumentException("Invalid callback outcome");
        };
        String occurred = text(body, "occurredAt");
        require(occurred.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,6})?Z"));
        var timestamp = OffsetDateTime.parse(occurred);
        require(timestamp.getYear() > 0);
        return new CallbackPayload(TopUpNetMockCallbackAuthenticator.PROVIDER_ID, correlation,
                Optional.empty(), Optional.of(event),
                Optional.of(transaction), kind, outcome, Optional.of(timestamp.toInstant()),
                Optional.of(new ProviderEvidence(reference)));
    }

    public record Reply(String disposition) {}
}
