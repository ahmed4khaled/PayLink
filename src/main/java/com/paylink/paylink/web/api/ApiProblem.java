package com.paylink.paylink.web.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Stable problem response shared by the HTTP and Spring Security boundaries. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiProblem(String type, String title, int status, String detail, String code,
        String correlationId, List<Violation> violations) {
    public ApiProblem {
        violations = violations == null || violations.isEmpty() ? null : List.copyOf(violations);
    }

    public record Violation(String field, String code, String message) { }
}
