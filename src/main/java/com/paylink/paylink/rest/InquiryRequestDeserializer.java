package com.paylink.paylink.rest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** Strict, inquiry-scoped parser for the published JSON shape. */
public final class InquiryRequestDeserializer extends StdDeserializer<InquiryRequest> {
    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    public InquiryRequestDeserializer() { super(InquiryRequest.class); }

    @Override
    public InquiryRequest deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            return context.reportInputMismatch(InquiryRequest.class, "Inquiry body must be an object");
        }
        UUID serviceId = null;
        var fields = new HashMap<String, String>();
        var seen = new HashSet<String>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                return context.reportInputMismatch(InquiryRequest.class, "Invalid inquiry object");
            }
            var name = parser.currentName();
            if (!seen.add(name)) {
                return context.reportInputMismatch(InquiryRequest.class, "Duplicate inquiry field");
            }
            parser.nextToken();
            if ("serviceId".equals(name)) {
                if (parser.currentToken() != JsonToken.VALUE_STRING) {
                    return context.reportInputMismatch(InquiryRequest.class, "serviceId must be a UUID string");
                }
                try {
                    var raw = parser.getString();
                    serviceId = UUID.fromString(raw);
                    if (!serviceId.toString().equalsIgnoreCase(raw) || serviceId.equals(new UUID(0, 0))) {
                        throw new IllegalArgumentException("Invalid UUID");
                    }
                } catch (IllegalArgumentException invalid) {
                    return context.reportInputMismatch(InquiryRequest.class, "serviceId must be a non-nil UUID");
                }
            } else if ("subscriberFields".equals(name)) {
                if (parser.currentToken() != JsonToken.START_OBJECT) {
                    return context.reportInputMismatch(InquiryRequest.class, "subscriberFields must be an object");
                }
                var nested = new HashSet<String>();
                while (parser.nextToken() != JsonToken.END_OBJECT) {
                    if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                        return context.reportInputMismatch(InquiryRequest.class, "Invalid subscriber fields");
                    }
                    var key = parser.currentName();
                    if (!nested.add(key) || !FIELD_NAME.matcher(key).matches()) {
                        return context.reportInputMismatch(InquiryRequest.class, "Invalid subscriber field name");
                    }
                    if (nested.size() > 16) {
                        return context.reportInputMismatch(InquiryRequest.class, "Too many subscriber fields");
                    }
                    parser.nextToken();
                    if (parser.currentToken() != JsonToken.VALUE_STRING) {
                        return context.reportInputMismatch(InquiryRequest.class, "Subscriber values must be strings");
                    }
                    var value = parser.getString();
                    if (value.isBlank() || value.length() > 128) {
                        return context.reportInputMismatch(InquiryRequest.class, "Invalid subscriber value");
                    }
                    fields.put(key, value);
                }
                if (nested.isEmpty()) {
                    return context.reportInputMismatch(InquiryRequest.class, "subscriberFields must not be empty");
                }
            } else {
                return context.reportInputMismatch(InquiryRequest.class, "Unknown inquiry field");
            }
        }
        if (parser.nextToken() != null) {
            return context.reportInputMismatch(InquiryRequest.class, "Only one inquiry JSON value is allowed");
        }
        if (serviceId == null || fields.isEmpty()) {
            return context.reportInputMismatch(InquiryRequest.class, "serviceId and subscriberFields are required");
        }
        return new InquiryRequest(serviceId, fields);
    }
}
