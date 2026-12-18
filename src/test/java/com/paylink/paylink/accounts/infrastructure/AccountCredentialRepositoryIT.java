package com.paylink.paylink.accounts.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AccountCredentialRepositoryIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(9000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountCredentialRepository credentials;

    @Autowired
    private CredentialService credentialService;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void persistsOnlyTheHashAndReloadsItsDatabaseGeneratedTimestamp() {
        var accountId = saveAccount();
        var rawPassword = "a password with spaces";
        var hash = credentialService.hash(rawPassword);

        var saved = credentials.saveAndFlush(new AccountCredentialEntity(accountId, hash));
        var reloaded = credentials.findById(accountId.value()).orElseThrow();

        assertEquals(hash, reloaded.passwordHash());
        assertNotNull(saved.changedAt());
        assertNotNull(reloaded.changedAt());
        assertTrue(credentialService.matches(rawPassword, reloaded.passwordHash()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_credentials "
                + "WHERE account_id = ? AND password_hash = ?", Integer.class,
                accountId.value(), rawPassword));
    }

    @Test
    void databaseRejectsCredentialsWithoutAnAccountAndBlankHashes() {
        var unknownAccount = new AccountId(UUID.randomUUID());
        assertThrows(DataIntegrityViolationException.class, () -> credentials.saveAndFlush(
                new AccountCredentialEntity(unknownAccount, "some-encoded-hash")));

        var accountId = saveAccount();
        assertThrows(DataIntegrityViolationException.class, () -> credentials.saveAndFlush(
                new AccountCredentialEntity(accountId, "   ")));
    }

    private AccountId saveAccount() {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+201002" + PHONE_SUFFIX.incrementAndGet(), "Sama Sayed",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        return id;
    }
}
