package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WalletCardCreditIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(8700);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private WalletPort wallet;
    @Autowired private AccountRepository accounts;
    @Autowired private WalletRepository wallets;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void postsProviderConfirmedCardCreditOnceAndRejectsChangedReplayMaterial() {
        var customer = account(AccountRole.CUSTOMER);
        var walletId = wallet(customer);
        var command = command(customer, walletId, "merchant-ref-card-1", "75.00", AccountRole.CUSTOMER);

        var posted = wallet.creditConfirmedCardTopUp(command);
        var replay = wallet.creditConfirmedCardTopUp(command);

        assertEquals(egp("75.00"), wallet.balance(walletId).available());
        assertEquals(posted.topUpId(), replay.topUpId());
        assertEquals(posted.movement(), replay.movement());
        assertTrue(replay.replay());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM top_ups WHERE top_up_id = ?",
                Integer.class, posted.topUpId()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE movement_id = ?",
                Integer.class, posted.movement().value()));
        assertEquals(0, jdbc.queryForObject("SELECT sum(signed_amount) FROM ledger_entries WHERE movement_id = ?",
                BigDecimal.class, posted.movement().value()).compareTo(BigDecimal.ZERO));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET' "
                + "AND object_reference = ?", Integer.class, posted.movement().value().toString()));
        assertThrows(WalletPort.WalletFailure.class, () -> wallet.creditConfirmedCardTopUp(
                command(customer, walletId, "merchant-ref-card-1", "80.00", AccountRole.CUSTOMER)));
        assertEquals(egp("75.00"), wallet.balance(walletId).available());
    }

    @Test
    void rejectsNonCustomerActorsAndWalletOwnershipMismatch() {
        var customer = account(AccountRole.CUSTOMER);
        var walletId = wallet(customer);
        var agent = account(AccountRole.AGENT);
        assertEquals(WalletPort.Error.ACCOUNT_ROLE_MISMATCH,
                assertThrows(WalletPort.WalletFailure.class,
                        () -> wallet.creditConfirmedCardTopUp(
                                command(agent, walletId, "bad-role", "10.00", AccountRole.AGENT)))
                        .error());
        var otherCustomer = account(AccountRole.CUSTOMER);
        assertEquals(WalletPort.Error.OWNERSHIP_MISMATCH,
                assertThrows(WalletPort.WalletFailure.class,
                        () -> wallet.creditConfirmedCardTopUp(command(otherCustomer, walletId,
                                "wrong-wallet-owner", "10.00", AccountRole.CUSTOMER)))
                        .error());
        assertEquals(egp("0.00"), wallet.balance(walletId).available());
    }

    private AccountId account(AccountRole role) {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+2010000" + PHONE_SUFFIX.incrementAndGet(),
                "Card Wallet Test", role, VerificationLevel.BASIC));
        return id;
    }

    private WalletId wallet(AccountId owner) {
        var id = UUID.randomUUID();
        wallets.saveAndFlush(new WalletEntity(id, owner.value()));
        ledgerAccounts.saveAllAndFlush(List.of(
                new LedgerAccountEntity(UUID.randomUUID(), id, LedgerAccountEntity.Kind.AVAILABLE),
                new LedgerAccountEntity(UUID.randomUUID(), id, LedgerAccountEntity.Kind.HELD)));
        return new WalletId(id);
    }

    private static ConfirmedCardTopUpCommand command(AccountId customer, WalletId wallet,
            String merchantReference, String amount, AccountRole actorRole) {
        return new ConfirmedCardTopUpCommand(customer, wallet, egp(amount), merchantReference,
                new Authenticated(customer, actorRole, new CorrelationId(UUID.randomUUID())));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
