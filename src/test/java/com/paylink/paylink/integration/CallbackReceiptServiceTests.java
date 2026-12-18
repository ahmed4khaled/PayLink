package com.paylink.paylink.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Optional;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackKind;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import org.junit.jupiter.api.Test;

class CallbackReceiptServiceTests {
    private static final ProviderCorrelation CORRELATION =
            new ProviderCorrelation("payment-0001");

    @Test
    void callbackPayloadRequiresStableCorrelationAndSafeFields() {
        var payload = callback("event-1", "tx-1", CallbackKind.CONFIRMED,
                Optional.of(new ProviderEvidence("ev-1")));

        assertEquals(CORRELATION, payload.correlation());

        assertThrows(IllegalArgumentException.class,
                () -> new CallbackPayload("ElectroCo", new ProviderCorrelation(""),
                        Optional.empty(), Optional.of("event-1"), Optional.empty(),
                        CallbackKind.CONFIRMED, "confirmed", Optional.empty(),
                        Optional.of(new ProviderEvidence("ev-1"))));
        assertThrows(IllegalArgumentException.class,
                () -> new CallbackPayload("ElectroCo", CORRELATION,
                        Optional.empty(), Optional.of("event-1"), Optional.empty(),
                        CallbackKind.CONFIRMED, "", Optional.empty(),
                        Optional.of(new ProviderEvidence("ev-1"))));
    }

    @Test
    void definitiveCallbackRequiresEvidence() {
        assertThrows(IllegalArgumentException.class,
                () -> callback("event-1", "tx-1", CallbackKind.CONFIRMED, Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> callback("event-1", "tx-1", CallbackKind.DEFINITIVELY_FAILED, Optional.empty()));
        assertEquals(CallbackDisposition.ACCEPTED, CallbackDisposition.ACCEPTED);
    }

    private static CallbackPayload callback(String eventId, String transactionReference,
            CallbackKind kind, Optional<ProviderEvidence> evidence) {
        return new CallbackPayload("ElectroCo", CORRELATION, Optional.of("payment-1"),
                Optional.of(eventId), Optional.of(transactionReference), kind, kind.name().toLowerCase(),
                Optional.of(Instant.parse("2026-12-17T12:00:00Z")), evidence);
    }
}
