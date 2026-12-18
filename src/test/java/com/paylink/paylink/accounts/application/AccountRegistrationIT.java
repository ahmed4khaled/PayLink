package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountEntity;
import com.paylink.paylink.wallet.infrastructure.LedgerAccountRepository;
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
class AccountRegistrationIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(200000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private AccountRegistrationService registration;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountCredentialRepository credentials;

    @Autowired
    private CredentialService credentialService;

    @Autowired
    private LedgerAccountRepository ledgerAccounts;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void registersCustomerWithNormalizedPhoneCredentialAndPersonalWalletAtomically() {
        var rawPassword = "registration password";
        var result = registration.register(new RegistrationCommand("Sama Sayed", "01001234567", rawPassword));

        var stored = accounts.findById(result.accountId().value()).orElseThrow();
        var storedCredential = credentials.findById(result.accountId().value()).orElseThrow();

        assertEquals("+201001234567", stored.normalizedPhone());
        assertEquals("Sama Sayed", stored.fullName());
        assertEquals("CUSTOMER", stored.role().name());
        assertEquals("BASIC", stored.verificationLevel().name());
        assertTrue(credentialService.matches(rawPassword, storedCredential.passwordHash()));
        assertFalse(storedCredential.passwordHash().contains(rawPassword));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM wallets WHERE account_id = ?", Integer.class,
                result.accountId().value()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM ledger_accounts WHERE wallet_id = ?"
                , Integer.class, result.personalWalletId().orElseThrow().value()));
    }

    @Test
    void rejectsDuplicatePhoneAfterCanonicalNormalization() {
        var phone = "+201001" + PHONE_SUFFIX.incrementAndGet();
        registration.register(new RegistrationCommand("First Customer", phone, "first password"));

        var failure = assertThrows(AccountRegistrationException.class,
                () -> registration.register(new RegistrationCommand("Second Customer",
                        "0" + phone.substring(3), "second password")));

        assertEquals(AccountRegistrationException.Reason.DUPLICATE_PHONE, failure.reason());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM accounts WHERE normalized_phone = ?",
                Integer.class, phone));
    }

    @Test
    void credentialPersistenceFailureRollsBackAccountWalletAndLedgerAccounts() {
        var phone = "+201001" + PHONE_SUFFIX.incrementAndGet();
        jdbc.execute("CREATE FUNCTION reject_test_credential() RETURNS trigger LANGUAGE plpgsql AS "
                + "'BEGIN RAISE EXCEPTION ''credential persistence failed''; END'");
        jdbc.execute("CREATE TRIGGER reject_test_credential BEFORE INSERT ON account_credentials "
                + "FOR EACH ROW EXECUTE FUNCTION reject_test_credential()");

        assertThrows(RuntimeException.class, () -> registration.register(
                new RegistrationCommand("Rollback Customer", phone, "rollback password")));

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM accounts WHERE normalized_phone = ?",
                Integer.class, phone));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM wallets w JOIN accounts a "
                + "ON a.account_id = w.account_id WHERE a.normalized_phone = ?", Integer.class, phone));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM ledger_accounts la JOIN wallets w "
                + "ON w.wallet_id = la.wallet_id JOIN accounts a ON a.account_id = w.account_id "
                + "WHERE a.normalized_phone = ?", Integer.class, phone));
        jdbc.execute("DROP TRIGGER reject_test_credential ON account_credentials");
        jdbc.execute("DROP FUNCTION reject_test_credential()");
    }

    @Test
    void failureAfterWalletAndLedgerWritesRollsBackAllRegistrationRows() {
        var phone = "+201001" + PHONE_SUFFIX.incrementAndGet();
        jdbc.execute("CREATE FUNCTION reject_test_ledger() RETURNS trigger LANGUAGE plpgsql AS "
                + "'BEGIN RAISE EXCEPTION ''ledger persistence failed''; END'");
        jdbc.execute("CREATE TRIGGER reject_test_ledger BEFORE INSERT ON ledger_accounts "
                + "FOR EACH ROW EXECUTE FUNCTION reject_test_ledger()");
        try {
            var failure = assertThrows(com.paylink.paylink.accounts.application.AccountRegistrationException.class,
                    () -> registration.register(new RegistrationCommand("Late Rollback", phone, "valid password")));
            assertEquals(com.paylink.paylink.accounts.application.AccountRegistrationException.Reason.PERSISTENCE_FAILURE,
                    failure.reason());
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM accounts WHERE normalized_phone = ?",
                    Integer.class, phone));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM account_credentials c JOIN accounts a "
                    + "ON a.account_id = c.account_id WHERE a.normalized_phone = ?", Integer.class, phone));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM wallets w JOIN accounts a "
                    + "ON a.account_id = w.account_id WHERE a.normalized_phone = ?", Integer.class, phone));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM ledger_accounts la JOIN wallets w "
                    + "ON w.wallet_id = la.wallet_id JOIN accounts a ON a.account_id = w.account_id "
                    + "WHERE a.normalized_phone = ?", Integer.class, phone));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_test_ledger ON ledger_accounts");
            jdbc.execute("DROP FUNCTION IF EXISTS reject_test_ledger()");
        }
    }

    @Test
    void postgresPersistsAndLoadsEverySchemaSupportedLedgerKind() {
        registration.register(new RegistrationCommand("Ledger Kind Customer",
                "+201001" + PHONE_SUFFIX.incrementAndGet(), "valid password"));
        var kinds = java.util.EnumSet.of(LedgerAccountEntity.Kind.AVAILABLE, LedgerAccountEntity.Kind.HELD,
                LedgerAccountEntity.Kind.CARD_CLEARING, LedgerAccountEntity.Kind.BILLER_PAYABLE,
                LedgerAccountEntity.Kind.FEE_INCOME);
        for (var kind : java.util.List.of(LedgerAccountEntity.Kind.CARD_CLEARING,
                LedgerAccountEntity.Kind.BILLER_PAYABLE, LedgerAccountEntity.Kind.FEE_INCOME)) {
            ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null, kind,
                    "system-" + kind.name().toLowerCase(java.util.Locale.ROOT)));
        }
        var loadedKinds = ledgerAccounts.findAll().stream().map(LedgerAccountEntity::kind)
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(loadedKinds.containsAll(kinds));
    }
}
