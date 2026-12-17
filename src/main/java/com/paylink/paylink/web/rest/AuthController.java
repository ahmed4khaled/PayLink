package com.paylink.paylink.web.rest;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.api.AuthenticationUseCases.LoginCommand;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.web.api.RequestCorrelation;
import com.paylink.paylink.web.security.AuthenticatedSessionContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** HTTP adapter for opaque authentication sessions. */
@RestController
public class AuthController {
    private final AuthenticationUseCases authentication;

    public AuthController(AuthenticationUseCases authentication) {
        this.authentication = authentication;
    }

    @PostMapping("/api/v1/auth/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest) {
        var result = authentication.login(new LoginCommand(request.phoneNumber(), request.password(),
                RequestCorrelation.get(servletRequest)));
        var response = new LoginResponse(result.token().value(), "Bearer", result.accountId().value(),
                result.role(), result.expiresAt());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(response);
    }

    @PostMapping("/api/v1/auth/logout")
    public ResponseEntity<Void> logout() {
        var session = AuthenticatedSessionContext.current();
        authentication.logout(session.sessionToken(), session.actor().correlationId());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").build();
    }

    public static final class LoginRequest {
        @JsonProperty("phoneNumber")
        @NotBlank
        @Size(max = 256)
        private String phoneNumber;

        @JsonProperty("password")
        @NotBlank
        @Size(max = 256)
        private String password;

        public String phoneNumber() { return phoneNumber; }

        public String password() { return password; }

        @JsonAnySetter
        public void rejectUnknown(String name, JsonNode value) {
            throw new IllegalArgumentException("Unexpected login request property");
        }

        @Override
        public String toString() {
            return "LoginRequest[phoneNumber=redacted, password=redacted]";
        }
    }

    public record LoginResponse(String accessToken, String tokenType, UUID accountId, AccountRole role,
            Instant expiresAt) {
        @Override
        public String toString() {
            return "LoginResponse[accessToken=redacted, tokenType=" + tokenType + ", accountId=" + accountId
                    + ", role=" + role + ", expiresAt=" + expiresAt + "]";
        }
    }
}
