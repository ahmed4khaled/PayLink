package com.paylink.paylink.web.security;

import java.util.Objects;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionToken;

/** In-memory request principal; its opaque bearer token is never included in its string form. */
public record AuthenticatedSession(ActorContext.Authenticated actor, SessionToken sessionToken) {
    public AuthenticatedSession {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(sessionToken);
    }

    @Override
    public String toString() {
        return "AuthenticatedSession[accountId=" + actor.accountId() + ", role=" + actor.role()
                + ", sessionToken=redacted]";
    }
}
