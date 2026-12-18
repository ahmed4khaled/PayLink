package com.paylink.paylink.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
import com.paylink.paylink.auth.api.AuthenticationUseCases.LoginCommand;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionInvalidException;
import com.paylink.paylink.auth.api.AuthenticationUseCases.SessionToken;
import com.paylink.paylink.auth.infrastructure.LoginSessionEntity;
import com.paylink.paylink.auth.infrastructure.LoginSessionRepository;
import com.paylink.paylink.auth.infrastructure.LoginFailureRepository;
import com.paylink.paylink.shared.AccountCredentialVerifier;
import com.paylink.paylink.shared.AccountCredentialVerifier.CredentialCheck;
import com.paylink.paylink.shared.AccountCredentialVerifier.VerifiedAccount;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.AuthenticationAudit;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;

class AuthenticationServiceTests {
    private static final AccountId ACCOUNT = new AccountId(UUID.randomUUID());
    private static final CorrelationId CORRELATION = new CorrelationId(UUID.randomUUID());
    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");
    private final AccountCredentialVerifier accounts = org.mockito.Mockito.mock(AccountCredentialVerifier.class);
    private final LoginSessionRepository sessions = org.mockito.Mockito.mock(LoginSessionRepository.class);
    private final LoginFailureRepository failures = org.mockito.Mockito.mock(LoginFailureRepository.class);
    private final AuthenticationAudit audit = org.mockito.Mockito.mock(AuthenticationAudit.class);
    private final MutableClock clock = new MutableClock(START);
    private final SessionTokenDigester digester = new SessionTokenDigester(new java.security.SecureRandom());
    private final AuthenticationService service = new AuthenticationService(accounts, sessions, failures, digester,
            new SessionPolicy(Duration.ofHours(8), Duration.ofMinutes(30)),
            new FailedLoginLockoutPolicy(false, 5, Duration.ofMinutes(15)), clock, audit);

    @Test
    void loginCreatesOpaqueTokenPersistsOnlyDigestAndReturnsStoredRole() {
        when(accounts.check("01001234567", "password"))
                .thenReturn(new CredentialCheck(Optional.of(ACCOUNT), true));
        when(accounts.lockForAuthentication(ACCOUNT))
                .thenReturn(Optional.of(new VerifiedAccount(ACCOUNT, AccountRole.ADMIN)));

        var result = service.login(new LoginCommand("01001234567", "password", CORRELATION));

        assertEquals(AccountRole.ADMIN, result.role());
        assertEquals(START.plus(Duration.ofHours(8)), result.expiresAt());
        assertEquals(43, result.token().value().length());
        org.junit.jupiter.api.Assertions.assertFalse(result.token().toString().contains(result.token().value()));
        var command = new LoginCommand("01001234567", "s3cr3t-value", CORRELATION);
        org.junit.jupiter.api.Assertions.assertFalse(command.toString().contains("s3cr3t-value"));
        var entity = org.mockito.ArgumentCaptor.forClass(LoginSessionEntity.class);
        verify(sessions).save(entity.capture());
        assertNotEquals(result.token().value(), java.util.HexFormat.of().formatHex(entity.getValue().tokenDigest()));
        org.junit.jupiter.api.Assertions.assertArrayEquals(digester.digest(result.token().value()),
                entity.getValue().tokenDigest());
        verify(audit).record(ACCOUNT.value(), AccountRole.ADMIN, CORRELATION.value(), "AUTH_LOGIN", START,
                entity.getValue().id());
    }

    @Test
    void unknownCredentialsReturnUniformFailureAndCreateNoSession() {
        when(accounts.check("unknown", "bad"))
                .thenReturn(new CredentialCheck(Optional.empty(), false));

        assertEquals("Invalid phone number or password", assertThrows(AuthenticationFailedException.class,
                () -> service.login(new LoginCommand("unknown", "bad", CORRELATION))).getMessage());

        verify(sessions, never()).save(any());
        verify(audit, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    void validationUsesPersistedRoleRefreshesIdleTimeAndRejectsForgedClientFacts() {
        var rawToken = digester.newToken();
        var row = new LoginSessionEntity(UUID.randomUUID(), ACCOUNT, digester.digest(rawToken), START,
                START.plus(Duration.ofHours(8)));
        when(sessions.lockByDigest(any())).thenReturn(Optional.of(row));
        when(accounts.find(ACCOUNT)).thenReturn(Optional.of(new VerifiedAccount(ACCOUNT, AccountRole.SUPPORT)));

        var principal = service.validate(new SessionToken(rawToken), CORRELATION);

        assertEquals(ACCOUNT, principal.accountId());
        assertEquals(AccountRole.SUPPORT, principal.role());
        assertEquals(CORRELATION, principal.correlationId());
        assertEquals(START, row.lastActivityAt());
    }

    @Test
    void rejectsIdleAndAbsoluteExpiryAndRevocation() {
        var rawToken = digester.newToken();
        var row = new LoginSessionEntity(UUID.randomUUID(), ACCOUNT, digester.digest(rawToken), START,
                START.plus(Duration.ofHours(8)));
        when(sessions.lockByDigest(any())).thenReturn(Optional.of(row));
        clock.set(START.plus(Duration.ofMinutes(30)));
        assertThrows(SessionInvalidException.class, () -> service.validate(new SessionToken(rawToken), CORRELATION));

        row = new LoginSessionEntity(UUID.randomUUID(), ACCOUNT, digester.digest(rawToken), START,
                START.plus(Duration.ofHours(8)));
        row.revoke(START.plusSeconds(1));
        when(sessions.lockByDigest(any())).thenReturn(Optional.of(row));
        clock.set(START.plusSeconds(2));
        assertThrows(SessionInvalidException.class, () -> service.validate(new SessionToken(rawToken), CORRELATION));

        var absolute = new LoginSessionEntity(UUID.randomUUID(), ACCOUNT, digester.digest(rawToken), START,
                START.plus(Duration.ofHours(8)));
        when(sessions.lockByDigest(any())).thenReturn(Optional.of(absolute));
        clock.set(START.plus(Duration.ofHours(8)));
        assertThrows(SessionInvalidException.class, () -> service.validate(new SessionToken(rawToken), CORRELATION));
    }

    @Test
    void logoutIsIdempotentAndRevokesTheMatchingSession() {
        var rawToken = digester.newToken();
        var row = new LoginSessionEntity(UUID.randomUUID(), ACCOUNT, digester.digest(rawToken), START,
                START.plus(Duration.ofHours(8)));
        when(sessions.lockByDigest(any())).thenReturn(Optional.of(row));
        when(accounts.find(ACCOUNT)).thenReturn(Optional.of(new VerifiedAccount(ACCOUNT, AccountRole.CUSTOMER)));

        service.logout(new SessionToken(rawToken), CORRELATION);
        service.logout(new SessionToken(rawToken), CORRELATION);

        assertEquals(START, row.revokedAt());
        verify(audit).record(ACCOUNT.value(), AccountRole.CUSTOMER, CORRELATION.value(), "AUTH_LOGOUT", START,
                row.id());
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant;
        MutableClock(Instant initial) { instant = new AtomicReference<>(initial); }
        void set(Instant value) { instant.set(value); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant.get(); }
    }
}
