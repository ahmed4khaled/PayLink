package com.paylink.paylink.accounts.application;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.junit.jupiter.api.Test;

class DemoPrivilegedProvisioningTests {
    private final AccountRepository accounts = org.mockito.Mockito.mock(AccountRepository.class);
    private final AccountCredentialRepository credentials =
            org.mockito.Mockito.mock(AccountCredentialRepository.class);
    private final CredentialService passwords = org.mockito.Mockito.mock(CredentialService.class);
    private final PhoneNumberNormalizer phones = new PhoneNumberNormalizer();
    private final AuditPort audit = org.mockito.Mockito.mock(AuditPort.class);
    private final DemoPrivilegedProvisioningConfiguration.Provisioner provisioner =
            new DemoPrivilegedProvisioningConfiguration.Provisioner(accounts, credentials, passwords, phones,
                    audit, Clock.fixed(Instant.parse("2026-12-16T20:30:00Z"), ZoneId.of("UTC")));

    @Test
    void provisionsAdminWithHashedCredentialAndAudit() {
        var config = new DemoPrivilegedProvisioningProperties.PrivilegedAccount("01001234567", "Demo Admin",
                "externally-supplied-secret");
        when(accounts.existsByNormalizedPhone("+201001234567")).thenReturn(false);
        when(passwords.hash("externally-supplied-secret")).thenReturn("argon2id-hash");

        provisioner.provision(config, AccountRole.ADMIN);

        var savedAccount = org.mockito.ArgumentCaptor.forClass(AccountEntity.class);
        var savedCredential = org.mockito.ArgumentCaptor.forClass(AccountCredentialEntity.class);
        verify(accounts).saveAndFlush(savedAccount.capture());
        verify(credentials).saveAndFlush(savedCredential.capture());
        verify(audit).append(any(AuditFact.class));
        org.junit.jupiter.api.Assertions.assertEquals(AccountRole.ADMIN, savedAccount.getValue().role());
        org.junit.jupiter.api.Assertions.assertEquals("+201001234567", savedAccount.getValue().normalizedPhone());
        org.junit.jupiter.api.Assertions.assertEquals("argon2id-hash", savedCredential.getValue().passwordHash());
        org.junit.jupiter.api.Assertions.assertFalse(config.toString().contains("externally-supplied-secret"));
    }

    @Test
    void preservesExistingAccountsAndDoesNotCreateDuplicateCredentialsOrAudit() {
        var existing = new AccountEntity(new com.paylink.paylink.shared.AccountIdentity.AccountId(
                java.util.UUID.randomUUID()), "+201001234568", "Existing Support", AccountRole.SUPPORT,
                com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC);
        when(accounts.findByNormalizedPhone("+201001234568")).thenReturn(java.util.Optional.of(existing));
        var config = new DemoPrivilegedProvisioningProperties.PrivilegedAccount("01001234568", "Replacement",
                "secret");

        provisioner.provision(config, AccountRole.SUPPORT);

        verify(accounts, never()).saveAndFlush(any());
        verify(credentials, never()).saveAndFlush(any());
        verify(passwords, never()).hash(any());
        verify(audit, never()).append(any(AuditFact.class));
    }

    @Test
    void rejectsMissingExternallyConfiguredCredentials() {
        assertThrows(IllegalStateException.class, () -> provisioner.provision(null, AccountRole.ADMIN));
        verify(accounts, never()).saveAndFlush(any());
    }

    @Test
    void refusesToTreatAnExistingDifferentRoleAsTheConfiguredPrivilegedAccount() {
        var existing = new AccountEntity(new com.paylink.paylink.shared.AccountIdentity.AccountId(
                java.util.UUID.randomUUID()), "+201001234569", "Existing Customer", AccountRole.CUSTOMER,
                com.paylink.paylink.accounts.api.AccountPort.VerificationLevel.BASIC);
        when(accounts.findByNormalizedPhone("+201001234569")).thenReturn(java.util.Optional.of(existing));
        var config = new DemoPrivilegedProvisioningProperties.PrivilegedAccount("01001234569", "Demo Admin",
                "secret");

        assertThrows(IllegalStateException.class, () -> provisioner.provision(config, AccountRole.ADMIN));
        verify(accounts, never()).saveAndFlush(any());
        verify(credentials, never()).saveAndFlush(any());
    }

    @Test
    void demoProvisioningRequiresDemoAndNeverProductionProfile() {
        var profiles = DemoPrivilegedProvisioningConfiguration.class.getAnnotation(org.springframework.context.annotation.Profile.class);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] {"demo & !prod & !production"}, profiles.value());
        var condition = DemoPrivilegedProvisioningConfiguration.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        org.junit.jupiter.api.Assertions.assertEquals("enabled", condition.name()[0]);
        org.junit.jupiter.api.Assertions.assertFalse(
                new DemoPrivilegedProvisioningProperties.PrivilegedAccount("x", "y", "secret")
                        .toString().contains("secret"));
    }

    @Test
    void productionProfileNamesSuppressPrivilegedDemoProvisionerEvenWhenOptedIn() {
        for (var productionProfile : java.util.List.of("prod", "production")) {
            new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                    .withUserConfiguration(DemoPrivilegedProvisioningConfiguration.class)
                    .withInitializer(context -> context.getEnvironment().setActiveProfiles("demo", productionProfile))
                    .withPropertyValues("paylink.demo.provisioning.enabled=true")
                    .run(context -> {
                        org.junit.jupiter.api.Assertions.assertTrue(context.isRunning());
                        org.junit.jupiter.api.Assertions.assertFalse(context.containsBean("demoPrivilegedProvisioner"));
                    });
        }
    }
}
