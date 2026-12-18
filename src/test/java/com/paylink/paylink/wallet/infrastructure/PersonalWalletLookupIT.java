package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.wallet.api.PersonalWalletLookup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PersonalWalletLookupIT {
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(8000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private PersonalWalletLookup personalWallets;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WalletRepository wallets;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void findsTheWalletOwnedByTheAccount() {
        var accountId = saveAccount();
        var walletId = UUID.randomUUID();
        wallets.saveAndFlush(new WalletEntity(walletId, accountId.value()));

        assertEquals(java.util.Optional.of(new WalletId(walletId)),
                personalWallets.findPersonalWalletId(accountId));
    }

    @Test
    void returnsEmptyWhenTheAccountHasNoWallet() {
        var accountId = saveAccount();

        assertTrue(personalWallets.findPersonalWalletId(accountId).isEmpty());
    }

    private AccountId saveAccount() {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+201001" + PHONE_SUFFIX.incrementAndGet(), "Sama Sayed",
                AccountRole.CUSTOMER, VerificationLevel.BASIC));
        return id;
    }
}
