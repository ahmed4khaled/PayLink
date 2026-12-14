package com.paylink.paylink.auth.application;

import java.time.Clock;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.infrastructure.LoginSessionEntity;
import com.paylink.paylink.auth.infrastructure.LoginSessionRepository;
import com.paylink.paylink.shared.AccountCredentialVerifier;
import com.paylink.paylink.shared.AuthenticationAudit;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns the session lifecycle; account credentials remain behind an Accounts API port. */
@Service
@Lazy
public class AuthenticationService implements AuthenticationUseCases {
    private final AccountCredentialVerifier accounts;
    private final LoginSessionRepository sessions;
    private final SessionTokenDigester tokens;
    private final SessionPolicy policy;
    private final Clock clock;
    private final AuthenticationAudit audit;

    public AuthenticationService(AccountCredentialVerifier accounts, LoginSessionRepository sessions,
            SessionTokenDigester tokens, SessionPolicy policy, Clock clock, AuthenticationAudit audit) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.tokens = tokens;
        this.policy = policy;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    @Transactional
    public LoginResult login(LoginCommand command) {
        var verified = accounts.verify(command.phoneNumber(), command.password())
                .orElseThrow(AuthenticationFailedException::new);
        var now = clock.instant();
        var token = tokens.newToken();
        var expiresAt = now.plus(policy.absoluteLifetime());
        var sessionId = UUID.randomUUID();
        sessions.save(new LoginSessionEntity(sessionId, verified.accountId(), tokens.digest(token), now,
                expiresAt));
        audit.record(verified.accountId().value(), verified.role(), command.correlationId().value(),
                "AUTH_LOGIN", now, sessionId);
        return new LoginResult(new SessionToken(token), verified.accountId(), verified.role(), expiresAt);
    }

    @Override
    @Transactional
    public ActorContext.Authenticated validate(SessionToken token, CorrelationId correlationId) {
        var now = clock.instant();
        var session = sessions.lockByDigest(tokens.digest(token.value()))
                .filter(found -> found.revokedAt() == null && found.expiresAt().isAfter(now)
                        && found.lastActivityAt().plus(policy.idleTimeout()).isAfter(now))
                .orElseThrow(SessionInvalidException::new);
        var account = accounts.find(session.accountId()).orElseThrow(SessionInvalidException::new);
        session.touch(now);
        return new ActorContext.Authenticated(account.accountId(), account.role(), correlationId);
    }

    @Override
    @Transactional
    public void logout(SessionToken token, CorrelationId correlationId) {
        var now = clock.instant();
        var found = sessions.lockByDigest(tokens.digest(token.value())).orElse(null);
        if (found == null || found.revokedAt() != null) {
            return;
        }
        found.revoke(now);
        var account = accounts.find(found.accountId()).orElseThrow(SessionInvalidException::new);
        audit.record(account.accountId().value(), account.role(), correlationId.value(),
                "AUTH_LOGOUT", now, found.id());
    }
}
