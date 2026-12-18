package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.integration.api.BillerCallbackPort;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackDisposition;
import com.paylink.paylink.integration.api.BillerCallbackPort.CallbackPayload;
import org.junit.jupiter.api.Test;

class ElectroCoCallbackControllerTests {
    @Test
    void returnsAcceptedDuplicateAndConflictStatuses() {
        var received = new AtomicReference<CallbackPayload>();
        var disposition = new java.util.concurrent.atomic.AtomicReference<CallbackDisposition>(
                CallbackDisposition.ACCEPTED);
        var callbacks = callbackPort(received, disposition);
        var controller = new ElectroCoCallbackController(callbacks);

        var accepted = controller.receive(validRequest());
        assertEquals(200, accepted.getStatusCode().value());
        assertEquals("ACCEPTED", accepted.getBody().disposition());

        disposition.set(CallbackDisposition.DUPLICATE);
        var duplicate = controller.receive(validRequest());
        assertEquals("DUPLICATE", duplicate.getBody().disposition());

        disposition.set(CallbackDisposition.CONFLICT);
        var conflict = controller.receive(validRequest());
        assertEquals(409, conflict.getStatusCode().value());
        assertEquals("CONFLICT", conflict.getBody().disposition());
    }

    @Test
    void rejectsInvalidCallbackPayload() {
        var controller = new ElectroCoCallbackController(new BillerCallbackPort() {
            @Override
            public CallbackDisposition record(CallbackPayload payload) {
                return CallbackDisposition.ACCEPTED;
            }
        });

        var invalid = controller.receive(new ElectroCoCallbackController.CallbackRequest(
                "", null, "event-1", null, "CONFIRMED", "confirmed", null, "ev-1"));
        assertEquals(400, invalid.getStatusCode().value());
        assertEquals("INVALID_CALLBACK", invalid.getBody().disposition());
    }

    private static BillerCallbackPort callbackPort(
            AtomicReference<CallbackPayload> received,
            AtomicReference<CallbackDisposition> disposition) {
        return payload -> {
            received.set(payload);
            return disposition.get();
        };
    }

    private static ElectroCoCallbackController.CallbackRequest validRequest() {
        return new ElectroCoCallbackController.CallbackRequest(
                "payment-0001", "payment-1", "event-1", "tx-1",
                "CONFIRMED", "confirmed", "2026-12-17T12:00:00Z", "ev-1");
    }
}
