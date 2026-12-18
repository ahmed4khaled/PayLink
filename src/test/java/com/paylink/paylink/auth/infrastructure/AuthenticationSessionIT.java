package com.paylink.paylink.auth.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.auth.api.AuthenticationUseCases.AuthenticationFailedException;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AuthenticationSessionIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private AuthenticationUseCases authentication;
    @Autowired private AccountRepository accounts;
    @Autowired private AccountCredentialRepository credentials;
    @Autowired private CredentialService credentialService;
    @Autowired private LoginSessionRepository sessions;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void authenticatesPersistsOnlyDigestResolvesTrustedRoleAndRevokes() {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, "+201001234569", "Auth integration",
                AccountRole.SUPPORT, VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(accountId, credentialService.hash("secret")));

        var result = authentication.login(new AuthenticationUseCases.LoginCommand("01001234569", "secret",
                new CorrelationId(UUID.randomUUID())));
        var second = authentication.login(new AuthenticationUseCases.LoginCommand("+20 100 123 4569", "secret",
                new CorrelationId(UUID.randomUUID())));
        var stored = sessions.findAll().stream().filter(row -> row.accountId().equals(accountId)).findFirst()
                .orElseThrow();

        assertEquals(32, stored.tokenDigest().length);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM login_sessions WHERE token_digest = ?",
                Integer.class, stored.tokenDigest()));
        assertEquals(accountId, authentication.validate(result.token(), new CorrelationId(UUID.randomUUID()))
                .accountId());
        assertEquals(AccountRole.SUPPORT, authentication.validate(result.token(),
                new CorrelationId(UUID.randomUUID())).role());
        authentication.logout(result.token(), new CorrelationId(UUID.randomUUID()));
        assertThrows(AuthenticationUseCases.SessionInvalidException.class,
                () -> authentication.validate(result.token(), new CorrelationId(UUID.randomUUID())));
        assertEquals(AccountRole.SUPPORT, authentication.validate(second.token(),
                new CorrelationId(UUID.randomUUID())).role());
    }

    @Test
    void rejectsWrongPasswordWithGenericFailure() {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, "+201001234570", "Auth integration",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(accountId, credentialService.hash("secret")));

        assertThrows(AuthenticationFailedException.class, () -> authentication.login(
                new AuthenticationUseCases.LoginCommand("01001234570", "incorrect",
                        new CorrelationId(UUID.randomUUID()))));
    }

    @Test
    void failedAuditRollsBackSessionCreation() {
        var accountId = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(accountId, "+201001234571", "Auth rollback",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        credentials.saveAndFlush(new AccountCredentialEntity(accountId, credentialService.hash("secret")));
        jdbc.execute("""
                CREATE FUNCTION reject_auth_login() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.action = 'AUTH_LOGIN' THEN RAISE EXCEPTION 'injected audit failure'; END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("CREATE TRIGGER reject_auth_login_trigger BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_auth_login()");
        try {
            assertThrows(RuntimeException.class, () -> authentication.login(
                    new AuthenticationUseCases.LoginCommand("01001234571", "secret",
                            new CorrelationId(UUID.randomUUID()))));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM login_sessions WHERE account_id = ?",
                    Integer.class, accountId.value()));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_auth_login_trigger ON audit_log_entries");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_auth_login()");
        }
    }
}
