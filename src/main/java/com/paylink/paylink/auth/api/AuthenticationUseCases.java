package com.paylink.paylink.auth.api;

import java.time.Instant;
import java.util.Objects;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;

/** Internal use cases for login, trusted session resolution and single-session logout. */
public interface AuthenticationUseCases {
    LoginResult login(LoginCommand command);

    ActorContext.Authenticated validate(SessionToken token, CorrelationId correlationId);

    void logout(SessionToken token, CorrelationId correlationId);

    record LoginCommand(String phoneNumber, String password, CorrelationId correlationId) {
        public LoginCommand {
            Objects.requireNonNull(phoneNumber);
            Objects.requireNonNull(password);
            Objects.requireNonNull(correlationId);
        }

        @Override
        public String toString() {
            return "LoginCommand[phoneNumber=redacted, password=redacted, correlationId="
                    + correlationId + "]";
        }
    }

    record SessionToken(String value) {
        public SessionToken {
            Objects.requireNonNull(value);
            if (!value.matches("^[A-Za-z0-9_-]{43}$")) {
                throw new IllegalArgumentException("Invalid session token");
            }
        }

        @Override
        public String toString() { return "SessionToken[redacted]"; }
    }

    record LoginResult(SessionToken token, AccountId accountId, AccountRole role, Instant expiresAt) {
        public LoginResult {
            Objects.requireNonNull(token);
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(role);
            Objects.requireNonNull(expiresAt);
        }
    }

    /** Identical outcome for unknown, incomplete and incorrect credentials. */
    final class AuthenticationFailedException extends RuntimeException {
        public AuthenticationFailedException() {
            super("Invalid phone number or password");
        }
    }

    final class SessionInvalidException extends RuntimeException {
        public SessionInvalidException() {
            super("Invalid or expired session");
        }
    }
}
