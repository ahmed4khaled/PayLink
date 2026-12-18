package com.paylink.paylink.rest;

import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Wire request deliberately contains only the caller's service and subscriber inputs. */
@JsonDeserialize(using = InquiryRequestDeserializer.class)
public record InquiryRequest(
        @NotNull UUID serviceId,
        @NotNull @Size(min = 1, max = 16) Map<@NotNull @Size(min = 1, max = 64) String,
                @NotNull @Size(min = 1, max = 128) String> subscriberFields) { }
