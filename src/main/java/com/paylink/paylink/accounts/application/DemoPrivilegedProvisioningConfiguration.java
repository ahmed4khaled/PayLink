package com.paylink.paylink.accounts.application;

import java.time.Clock;
import java.util.UUID;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialEntity;
import com.paylink.paylink.accounts.infrastructure.AccountCredentialRepository;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.accounts.infrastructure.CredentialService;
import com.paylink.paylink.audit.api.AuditPort;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.auth.api.ActorContext.SystemActor;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;

/** One-shot demo provisioning, present only in an explicitly enabled non-production demo profile. */
@Configuration(proxyBeanMethods = false)
@Profile("demo & !prod & !production")
@ConditionalOnProperty(prefix = "paylink.demo.provisioning", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(DemoPrivilegedProvisioningProperties.class)
public class DemoPrivilegedProvisioningConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(DemoPrivilegedProvisioningConfiguration.class);

    @Bean
    Provisioner demoPrivilegedProvisioner(AccountRepository accounts, AccountCredentialRepository credentials,
            CredentialService passwords, PhoneNumberNormalizer phones, AuditPort audit, Clock clock) {
        return new Provisioner(accounts, credentials, passwords, phones, audit, clock);
    }

    @Bean
    ApplicationRunner demoPrivilegedProvisioningRunner(DemoPrivilegedProvisioningProperties properties,
            Provisioner provisioner) {
        return arguments -> {
            provisioner.provision(properties.admin(), AccountRole.ADMIN);
            provisioner.provision(properties.support(), AccountRole.SUPPORT);
        };
    }

    public static class Provisioner {
        private final AccountRepository accounts;
        private final AccountCredentialRepository credentials;
        private final CredentialService passwords;
        private final PhoneNumberNormalizer phones;
        private final AuditPort audit;
        private final Clock clock;

        public Provisioner(AccountRepository accounts, AccountCredentialRepository credentials,
                CredentialService passwords, PhoneNumberNormalizer phones, AuditPort audit, Clock clock) {
            this.accounts = accounts;
            this.credentials = credentials;
            this.passwords = passwords;
            this.phones = phones;
            this.audit = audit;
            this.clock = clock;
        }

        @Transactional
        public void provision(DemoPrivilegedProvisioningProperties.PrivilegedAccount configured,
                AccountRole role) {
            if (configured == null || configured.phone() == null || configured.fullName() == null
                    || configured.fullName().isBlank() || configured.password() == null
                    || configured.password().isBlank()) {
                throw new IllegalStateException("Demo privileged credentials must be externally configured");
            }
            var normalizedPhone = phones.normalize(configured.phone());
            var existing = accounts.findByNormalizedPhone(normalizedPhone);
            if (existing.isPresent()) {
                if (existing.orElseThrow().role() != role) {
                    throw new IllegalStateException("Configured demo phone belongs to a different account role");
                }
                LOG.info("Demo {} account already exists; provisioning skipped", role);
                return;
            }

            var accountId = new AccountId(UUID.randomUUID());
            accounts.saveAndFlush(new AccountEntity(accountId, normalizedPhone, configured.fullName(), role,
                    VerificationLevel.BASIC));
            credentials.saveAndFlush(new AccountCredentialEntity(accountId, passwords.hash(configured.password())));
            var correlation = new CorrelationId(UUID.randomUUID());
            audit.append(new AuditFact(UUID.randomUUID(), new SystemActor("DEMO_PROVISIONING", correlation),
                    "PRIVILEGED_ACCOUNT_PROVISIONED", "DEMO_INITIALIZATION", clock.instant(), "ACCOUNTS",
                    accountId.value().toString(), java.util.Optional.empty()));
        }
    }
}
