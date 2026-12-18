package com.paylink.paylink.web.security;

import java.io.IOException;

import tools.jackson.databind.ObjectMapper;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.web.api.ApiProblem;
import com.paylink.paylink.web.api.RequestCorrelation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/** Writes safe RFC 9457-style errors for failures raised before controller advice runs. */
@Component
public class ApiProblemWriter {
    private final ObjectMapper objectMapper;

    public ApiProblemWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, int status,
            String title, String detail, String code) throws IOException {
        CorrelationId correlationId = RequestCorrelation.get(request);
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("X-Correlation-Id", correlationId.value().toString());
        objectMapper.writeValue(response.getOutputStream(), new ApiProblem("about:blank", title, status,
                detail, code, correlationId.value().toString(), null));
    }
}
