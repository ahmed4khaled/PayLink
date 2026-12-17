package com.paylink.paylink.web.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Pattern;

import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionToken;
import com.paylink.paylink.web.api.RequestCorrelation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Resolves opaque sessions through Authentication and builds a server-trusted Spring principal. */
public class BearerTokenAuthenticationFilter extends OncePerRequestFilter {
    private static final Pattern BEARER = Pattern.compile("(?i)^Bearer +([A-Za-z0-9_-]{43})$");

    private final AuthenticationUseCases authentication;
    private final ApiProblemWriter problems;

    public BearerTokenAuthenticationFilter(AuthenticationUseCases authentication, ApiProblemWriter problems) {
        this.authentication = authentication;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try {
            List<String> authorization = headerValues(request, HttpHeaders.AUTHORIZATION);
            if (authorization.isEmpty()) {
                filterChain.doFilter(request, response);
                return;
            }
            if (authorization.size() != 1) {
                unauthorized(request, response);
                return;
            }
            var matcher = BEARER.matcher(authorization.getFirst());
            if (!matcher.matches()) {
                unauthorized(request, response);
                return;
            }
            SessionToken token;
            try {
                token = new SessionToken(matcher.group(1));
                var actor = authentication.validate(token, RequestCorrelation.get(request));
                var principal = new AuthenticatedSession(actor, token);
                var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + actor.role().name()));
                var springAuthentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(springAuthentication);
            } catch (AuthenticationUseCases.SessionInvalidException | IllegalArgumentException invalid) {
                unauthorized(request, response);
                return;
            } catch (RuntimeException unavailable) {
                problems.write(request, response, 500, "Internal server error",
                        "The request could not be completed.", "INTERNAL_ERROR");
                return;
            }
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void unauthorized(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"PayLink\"");
        problems.write(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                "Authentication required", "A valid authenticated session is required.",
                "AUTHENTICATION_REQUIRED");
    }

    private static List<String> headerValues(HttpServletRequest request, String name) {
        List<String> values = new ArrayList<>();
        Enumeration<String> enumeration = request.getHeaders(name);
        while (enumeration != null && enumeration.hasMoreElements()) {
            values.add(enumeration.nextElement());
        }
        return values;
    }
}
