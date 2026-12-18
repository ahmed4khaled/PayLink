package com.paylink.paylink.rest;

import java.util.UUID;

import tools.jackson.databind.annotation.JsonDeserialize;

/** Wire input contains only the immutable accepted quote and caller idempotency key. */
@JsonDeserialize(using = PaymentRequestDeserializer.class)
public record PaymentRequest(UUID quoteId, String idempotencyKey) { }
