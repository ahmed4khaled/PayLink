package com.paylink.paylink.rest;

import java.util.HashSet;
import java.util.UUID;
import java.util.regex.Pattern;

import com.paylink.paylink.shared.ContractValues;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** Strict parser for the payment request's two approved fields. */
public final class PaymentRequestDeserializer extends StdDeserializer<PaymentRequest> {
    private static final UUID NIL = new UUID(0, 0);
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

    public PaymentRequestDeserializer() { super(PaymentRequest.class); }

    @Override
    public PaymentRequest deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            return context.reportInputMismatch(PaymentRequest.class, "Payment body must be an object");
        }
        UUID quoteId = null;
        String idempotencyKey = null;
        var seen = new HashSet<String>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                return context.reportInputMismatch(PaymentRequest.class, "Invalid payment object");
            }
            var name = parser.currentName();
            if (!seen.add(name)) {
                return context.reportInputMismatch(PaymentRequest.class, "Duplicate payment field");
            }
            parser.nextToken();
            if ("quoteId".equals(name)) {
                if (parser.currentToken() != JsonToken.VALUE_STRING) {
                    return context.reportInputMismatch(PaymentRequest.class, "quoteId must be a UUID string");
                }
                var raw = parser.getString();
                try {
                    quoteId = UUID.fromString(raw);
                    if (!quoteId.toString().equalsIgnoreCase(raw) || NIL.equals(quoteId)) {
                        throw new IllegalArgumentException("Invalid quote ID");
                    }
                    ContractValues.id(quoteId);
                } catch (IllegalArgumentException invalid) {
                    return context.reportInputMismatch(PaymentRequest.class, "quoteId must be a non-nil UUID");
                }
            } else if ("idempotencyKey".equals(name)) {
                if (parser.currentToken() != JsonToken.VALUE_STRING) {
                    return context.reportInputMismatch(PaymentRequest.class, "idempotencyKey must be a string");
                }
                idempotencyKey = parser.getString();
                if (!IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
                    return context.reportInputMismatch(PaymentRequest.class, "idempotencyKey is invalid");
                }
            } else {
                return context.reportInputMismatch(PaymentRequest.class, "Unknown payment field");
            }
        }
        if (parser.nextToken() != null) {
            return context.reportInputMismatch(PaymentRequest.class, "Only one payment JSON value is allowed");
        }
        if (quoteId == null || idempotencyKey == null) {
            return context.reportInputMismatch(PaymentRequest.class, "quoteId and idempotencyKey are required");
        }
        return new PaymentRequest(quoteId, idempotencyKey);
    }
}
