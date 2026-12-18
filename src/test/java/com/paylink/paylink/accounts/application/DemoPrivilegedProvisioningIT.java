package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@ActiveProfiles("demo")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "paylink.demo.provisioning.enabled=true",
        "paylink.demo.provisioning.admin.phone=01001234991",
        "paylink.demo.provisioning.admin.full-name=Test Demo Admin",
        "paylink.demo.provisioning.admin.password=external-test-admin-secret",
        "paylink.demo.provisioning.support.phone=01001234992",
        "paylink.demo.provisioning.support.full-name=Test Demo Support",
        "paylink.demo.provisioning.support.password=external-test-support-secret"
})
class DemoPrivilegedProvisioningIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private AccountRepository accounts;
    @Autowired private AccountCredentialRepository credentials;
    @Autowired private CredentialService passwordService;
    @Autowired private DemoPrivilegedProvisioningConfiguration.Provisioner provisioner;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void runnerCreatesOnlyConfiguredRolesWithArgon2AndRepeatedInitializationPreservesRows() {
        var admin = accounts.findByNormalizedPhone("+201001234991").orElseThrow();
        var support = accounts.findByNormalizedPhone("+201001234992").orElseThrow();
        assertEquals(AccountRole.ADMIN, admin.role());
        assertEquals(AccountRole.SUPPORT, support.role());
        assertTrue(passwordService.matches("external-test-admin-secret",
                credentials.findById(admin.accountId().value()).orElseThrow().passwordHash()));
        assertTrue(passwordService.matches("external-test-support-secret",
                credentials.findById(support.accountId().value()).orElseThrow().passwordHash()));
        assertNotEquals("external-test-admin-secret",
                credentials.findById(admin.accountId().value()).orElseThrow().passwordHash());

        var originalHash = credentials.findById(admin.accountId().value()).orElseThrow().passwordHash();
        provisioner.provision(new DemoPrivilegedProvisioningProperties.PrivilegedAccount("01001234991",
                "Changed Name", "replacement-secret"), AccountRole.ADMIN);

        assertEquals("Test Demo Admin", accounts.findById(admin.accountId().value()).orElseThrow().fullName());
        assertEquals(originalHash, credentials.findById(admin.accountId().value()).orElseThrow().passwordHash());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM accounts WHERE normalized_phone = ? "
                + "AND role = ?", Integer.class, "+201001234991", "ADMIN"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE action = ? "
                + "AND object_reference = ?", Integer.class, "PRIVILEGED_ACCOUNT_PROVISIONED",
                admin.accountId().value().toString()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM accounts WHERE account_id IN (?, ?)", Integer.class,
                admin.accountId().value(), support.accountId().value()));
    }
}
