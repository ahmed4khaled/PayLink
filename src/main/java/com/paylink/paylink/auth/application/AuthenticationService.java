package com.paylink.paylink.auth.application;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.infrastructure.LoginSessionEntity;
import com.paylink.paylink.auth.infrastructure.LoginSessionRepository;
import com.paylink.paylink.auth.infrastructure.LoginFailureEntity;
import com.paylink.paylink.auth.infrastructure.LoginFailureRepository;
import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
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
    private final LoginFailureRepository failures;
    private final SessionTokenDigester tokens;
    private final SessionPolicy policy;
    private final FailedLoginLockoutPolicy lockoutPolicy;
    private final Clock clock;
    private final AuthenticationAudit audit;

    public AuthenticationService(AccountCredentialVerifier accounts, LoginSessionRepository sessions,
            LoginFailureRepository failures, SessionTokenDigester tokens, SessionPolicy policy,
            FailedLoginLockoutPolicy lockoutPolicy, Clock clock, AuthenticationAudit audit) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.failures = failures;
        this.tokens = tokens;
        this.policy = policy;
        this.lockoutPolicy = lockoutPolicy;
        this.clock = clock;
        this.audit = audit;
    }

    @Override
    @Transactional(noRollbackFor = AuthenticationFailedException.class)
    public LoginResult login(LoginCommand command) {
        var credentialCheck = accounts.check(command.phoneNumber(), command.password());
        var accountId = credentialCheck.accountId().orElseThrow(AuthenticationFailedException::new);
        var verified = accounts.lockForAuthentication(accountId)
                .orElseThrow(AuthenticationFailedException::new);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (lockoutPolicy.enabled() && rejectOrRecordFailure(verified, credentialCheck.passwordMatches(),
                command.correlationId().value(), now)) {
            throw new AuthenticationFailedException();
        }
        if (!credentialCheck.passwordMatches()) {
            throw new AuthenticationFailedException();
        }
        if (lockoutPolicy.enabled()) {
            failures.deleteById(accountId.value());
        }
        var token = tokens.newToken();
        var expiresAt = now.plus(policy.absoluteLifetime());
        var sessionId = UUID.randomUUID();
        sessions.save(new LoginSessionEntity(sessionId, verified.accountId(), tokens.digest(token), now,
                expiresAt));
        audit.record(verified.accountId().value(), verified.role(), command.correlationId().value(),
                "AUTH_LOGIN", now, sessionId);
        return new LoginResult(new SessionToken(token), verified.accountId(), verified.role(), expiresAt);
    }

    private boolean rejectOrRecordFailure(AccountCredentialVerifier.VerifiedAccount account,
            boolean passwordMatches, UUID correlationId, java.time.Instant now) {
        var existing = failures.lockByAccountId(account.accountId().value()).orElse(null);
        boolean lockExpired = false;
        if (existing != null && existing.lockedUntil() != null) {
            if (existing.lockedUntil().isAfter(now)) {
                audit.recordFailure(account.accountId().value(), correlationId, "AUTH_LOGIN_REJECTED_LOCKED",
                        "LOCKOUT_ACTIVE", now, UUID.randomUUID());
                return true;
            }
            lockExpired = true;
        }
        if (passwordMatches) {
            return false;
        }
        int attempts = existing == null || lockExpired ? 1 : existing.failedAttempts() + 1;
        var lockUntil = attempts >= lockoutPolicy.maximumFailedAttempts()
                ? now.plus(lockoutPolicy.lockoutDuration()) : null;
        if (existing == null) {
            failures.save(new LoginFailureEntity(account.accountId().value(), attempts, lockUntil, now));
        } else {
            existing.setFailureState(attempts, lockUntil, now);
        }
        audit.recordFailure(account.accountId().value(), correlationId,
                lockUntil == null ? "AUTH_LOGIN_FAILED" : "AUTH_LOGIN_LOCKED",
                lockUntil == null ? "INVALID_CREDENTIALS" : "LOCKOUT_THRESHOLD_REACHED",
                now, UUID.randomUUID());
        return true;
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
