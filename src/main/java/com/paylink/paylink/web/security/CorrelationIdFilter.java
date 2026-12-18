package com.paylink.paylink.web.security;

import java.io.IOException;
import java.util.Enumeration;
import java.util.UUID;

import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.web.api.RequestCorrelation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/** Accepts one canonical non-nil UUID or assigns one before authentication and error handling. */
public class CorrelationIdFilter extends OncePerRequestFilter {
    private final ApiProblemWriter problems;

    public CorrelationIdFilter(ApiProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        CorrelationId correlationId;
        try {
            correlationId = resolve(request);
        } catch (IllegalArgumentException invalid) {
            correlationId = new CorrelationId(UUID.randomUUID());
            request.setAttribute(RequestCorrelation.ATTRIBUTE, correlationId);
            response.setHeader("X-Correlation-Id", correlationId.value().toString());
            problems.write(request, response, HttpServletResponse.SC_BAD_REQUEST,
                    "Request validation failed", "One or more request values are invalid.", "VALIDATION_FAILED");
            return;
        }
        request.setAttribute(RequestCorrelation.ATTRIBUTE, correlationId);
        response.setHeader("X-Correlation-Id", correlationId.value().toString());
        filterChain.doFilter(request, response);
    }

    private CorrelationId resolve(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders("X-Correlation-Id");
        if (headers == null || !headers.hasMoreElements()) {
            return new CorrelationId(UUID.randomUUID());
        }
        String value = headers.nextElement();
        if (headers.hasMoreElements() || value == null || value.isBlank()) {
            throw new IllegalArgumentException("Invalid correlation header");
        }
        UUID parsed;
        try {
            parsed = UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid correlation header", invalid);
        }
        if (!parsed.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Invalid correlation header");
        }
        return new CorrelationId(parsed);
    }
}
