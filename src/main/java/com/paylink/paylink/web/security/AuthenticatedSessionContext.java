package com.paylink.paylink.web.security;

import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Accesses only the trusted principal installed by the bearer authentication filter. */
public final class AuthenticatedSessionContext {
    private AuthenticatedSessionContext() { }

    public static AuthenticatedSession current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedSession session) {
            return session;
        }
        throw new IllegalStateException("Authenticated session is unavailable");
    }

    public static Authenticated actor() {
        return current().actor();
    }
}
