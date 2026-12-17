package com.paylink.paylink.web.api;

import java.util.UUID;

import com.paylink.paylink.shared.ContractIds.CorrelationId;
import jakarta.servlet.http.HttpServletRequest;

/** Resolves the correlation value established by the first HTTP filter. */
public final class RequestCorrelation {
    public static final String ATTRIBUTE = RequestCorrelation.class.getName() + ".id";

    private RequestCorrelation() { }

    public static CorrelationId get(HttpServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof CorrelationId correlationId
                ? correlationId : new CorrelationId(UUID.randomUUID());
    }
}
