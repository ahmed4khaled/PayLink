package com.paylink.paylink.integration.electroco;

import java.time.Instant;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerCallbackPort;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackKind;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/callbacks/electroco")
public class ElectroCoCallbackController {
    private final BillerCallbackPort callbacks;

    public ElectroCoCallbackController(BillerCallbackPort callbacks) {
        this.callbacks = callbacks;
    }

    @PostMapping
    public ResponseEntity<CallbackResponse> receive(@RequestBody CallbackRequest request) {
        try {
            var payload = request.toPayload();
            var disposition = callbacks.record(payload);
            if (disposition == CallbackDisposition.CONFLICT) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new CallbackResponse("CONFLICT"));
            }
            return ResponseEntity.ok(new CallbackResponse(disposition.name()));
        } catch (IllegalArgumentException | NullPointerException exception) {
            return ResponseEntity.badRequest().body(new CallbackResponse("INVALID_CALLBACK"));
        }
    }

    public record CallbackRequest(String correlation, String paymentReference, String eventId,
            String providerTransactionReference, String kind, String reasonCode,
            String occurredAt, String evidenceReference) {
        CallbackPayload toPayload() {
            var kindValue = CallbackKind.valueOf(kind);
            var occurred = occurredAt == null || occurredAt.isBlank()
                    ? Optional.<Instant>empty()
                    : Optional.of(Instant.parse(occurredAt));
            var evidence = evidenceReference == null || evidenceReference.isBlank()
                    ? Optional.<ProviderEvidence>empty()
                    : Optional.of(new ProviderEvidence(evidenceReference));
            return new CallbackPayload("ElectroCo", new ProviderCorrelation(correlation),
                    Optional.ofNullable(paymentReference), Optional.ofNullable(eventId),
                    Optional.ofNullable(providerTransactionReference), kindValue, reasonCode,
                    occurred, evidence);
        }
    }

    public record CallbackResponse(String disposition) {}
}
