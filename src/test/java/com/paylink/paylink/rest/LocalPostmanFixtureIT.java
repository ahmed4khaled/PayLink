package com.paylink.paylink.rest;

import java.math.BigDecimal;
import java.util.UUID;

import com.paylink.paylink.accounts.application.AccountRegistrationService;
import com.paylink.paylink.accounts.application.RegistrationCommand;
import com.paylink.paylink.auth.api.AuthenticationUseCases;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit opt-in, test-scope fixture. It creates credentials through production services and no HTTP backdoor. */
@EnabledIfEnvironmentVariable(named = "PAYLINK_ENABLE_POSTMAN_FIXTURE", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LocalPostmanFixtureIT {
    @Autowired private AccountRegistrationService registration;
    @Autowired private AuthenticationUseCases authentication;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void localDatabase(DynamicPropertyRegistry registry) {
        var url = required("PAYLINK_POSTMAN_DB_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/paylink([?].*)?")) {
            throw new IllegalStateException("Postman fixture is restricted to loopback PostgreSQL database 'paylink'");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> required("PAYLINK_POSTMAN_DB_USER"));
        registry.add("spring.datasource.password", () -> required("PAYLINK_POSTMAN_DB_PASSWORD"));
    }

    @Test
    void createsOneLocalAccountAndPaymentFixture() {
        var phone = "+201001" + String.format("%06d", System.currentTimeMillis() % 1_000_000L);
        var password = required("PAYLINK_POSTMAN_PASSWORD");
        if (password.length() < 12) throw new IllegalArgumentException("Fixture password must contain 12 characters");
        var account = registration.register(new RegistrationCommand("Local Postman Customer", phone, password));
        var session = authentication.login(new AuthenticationUseCases.LoginCommand(phone, password,
                new CorrelationId(UUID.randomUUID())));
        var serviceId = createService();
        seedLocalFunds(account.personalWalletId().orElseThrow().value());
        System.out.println("PayLink Postman local fixture:");
        System.out.println("  bearerToken=" + session.token().value());
        System.out.println("  serviceId=" + serviceId);
        System.out.println("  wallet funding: EGP 500.00, scoped to the new local account");
        System.out.println("Copy the token and serviceId into the PayLink Local Postman environment.");
    }

    private UUID createService() {
        var existing = jdbc.query("SELECT biller_id FROM billers WHERE code = 'ElectroCo'",
                rows -> rows.next() ? rows.getObject(1, UUID.class) : null);
        var billerId = existing == null ? UUID.randomUUID() : existing;
        if (existing == null) jdbc.update("INSERT INTO billers (biller_id, code, display_name) "
                + "VALUES (?, 'ElectroCo', 'ElectroCo Local Fixture')", billerId);
        var serviceId = UUID.randomUUID();
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, ?, 'Local Postman Electricity')", serviceId, billerId, "electricity-" + serviceId);
        jdbc.update("INSERT INTO service_input_fields (service_id, field_name, required, max_length) "
                + "VALUES (?, 'meterNumber', true, 32)", serviceId);
        jdbc.update("INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee, active) "
                + "VALUES (?, ?, 'FIXED', 2.50, true)", UUID.randomUUID(), serviceId);
        return serviceId;
    }

    private void seedLocalFunds(UUID walletId) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var amount = new BigDecimal("500.00");
            var available = jdbc.queryForObject("SELECT ledger_account_id FROM ledger_accounts "
                    + "WHERE wallet_id = ? AND kind = 'AVAILABLE'", UUID.class, walletId);
            var clearingId = UUID.randomUUID();
            jdbc.update("INSERT INTO ledger_accounts (ledger_account_id, kind, system_code) "
                    + "VALUES (?, 'CARD_CLEARING', ?)", clearingId, "POSTMAN_LOCAL_CLEARING." + clearingId);
            var topUpId = UUID.randomUUID();
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, status) "
                    + "VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')", topUpId, walletId,
                    "postman-local-" + topUpId, amount);
            var movementId = UUID.randomUUID();
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movementId, "postman-local-seed:" + movementId,
                    walletId, topUpId);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movementId, clearingId, amount.negate(), movementId,
                    available, amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movementId);
        });
    }

    private static String required(String key) {
        var value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException(key + " must be set");
        return value;
    }
}
