package com.paylink.paylink.rest;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;

import com.paylink.paylink.accounts.application.AccountRegistrationService;
import com.paylink.paylink.accounts.application.RegistrationCommand;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Explicit opt-in, test-scope fixture. It creates credentials through production services and no HTTP backdoor. */
@EnabledIfEnvironmentVariable(named = "PAYLINK_ENABLE_POSTMAN_FIXTURE", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LocalPostmanFixtureIT {
    @Autowired private AccountRegistrationService registration;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WalletPort wallet;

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
        var serviceId = createService();
        var walletId = account.personalWalletId().orElseThrow();
        var amount = new Money(new BigDecimal("500.00"), Currency.getInstance("EGP"));
        var actor = new Authenticated(account.accountId(), AccountRole.CUSTOMER,
                new CorrelationId(UUID.randomUUID()));
        // Explicit synthetic confirmation is confined to this opt-in fixture.
        var funding = wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(
                account.accountId(), walletId, amount, "postman-local-" + UUID.randomUUID(), actor));
        assertEquals(amount, wallet.balanceForActor(actor).available());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE movement_id=?",
                Integer.class, funding.movement().value()));
        System.out.println("PayLink Postman local fixture:");
        System.out.println("  loginPhone=" + phone);
        System.out.println("  serviceId=" + serviceId);
        System.out.println("  wallet funding: EGP 500.00, scoped to the new local account");
        System.out.println("Log in with the fixture password and copy the serviceId into the PayLink Local Postman environment.");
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

    private static String required(String key) {
        var value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException(key + " must be set");
        return value;
    }
}
