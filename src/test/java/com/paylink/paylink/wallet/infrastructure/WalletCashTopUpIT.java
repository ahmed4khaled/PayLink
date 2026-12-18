package com.paylink.paylink.wallet.infrastructure;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.application.AccountCashTopUpService;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CashTopUpCommand;
import com.paylink.paylink.wallet.api.WalletPort.ConfirmedCardTopUpCommand;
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
class WalletCashTopUpIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(8900);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private AccountCashTopUpService cashTopUps;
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
    void transfersAgentFundsOnceAndReplaysOnlyMatchingMaterial() {
        var agent = account(AccountRole.AGENT);
        var customer = account(AccountRole.CUSTOMER);
        var source = wallet(agent);
        var destination = wallet(customer);
        fund(source, agent, "500.00", "cash-source");
        fund(destination, customer, "100.00", "cash-destination");
        var command = command(agent, customer, "cash-key-1", "125.00");

        var posted = cashTopUps.transfer(command);
        var replay = cashTopUps.transfer(command);

        assertEquals(egp("375.00"), wallet.balance(source).available());
        assertEquals(egp("225.00"), wallet.balance(destination).available());
        assertEquals(posted.topUpId(), replay.topUpId());
        assertEquals(posted.movement(), replay.movement());
        assertTrue(replay.replay());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE movement_id = ?",
                Integer.class, posted.movement().value()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET' "
                + "AND object_reference = ?", Integer.class, posted.movement().value().toString()));
        assertEquals(WalletPort.Error.OPERATION_CONFLICT,
                assertThrows(WalletPort.WalletFailure.class,
                        () -> cashTopUps.transfer(command(agent, customer, "cash-key-1", "126.00")))
                        .error());
    }

    @Test
    void validatesPersistedRolesAndRejectsInsufficientFundsWithoutPosting() {
        var customer = account(AccountRole.CUSTOMER);
        var recipient = account(AccountRole.CUSTOMER);
        var source = wallet(customer);
        var destination = wallet(recipient);
        var wrongRole = assertThrows(SecurityException.class,
                () -> cashTopUps.transfer(command(customer, recipient, "wrong-role", "1.00")));
        assertTrue(wrongRole.getMessage().contains("AGENT"));

        var agent = account(AccountRole.AGENT);
        var agentWallet = wallet(agent);
        assertEquals(WalletPort.Error.INSUFFICIENT_FUNDS,
                assertThrows(WalletPort.WalletFailure.class,
                        () -> cashTopUps.transfer(command(agent, recipient, "empty-agent", "1.00")))
                        .error());
        assertEquals(egp("0.00"), wallet.balance(destination).available());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM financial_movements WHERE wallet_id IN (?, ?) "
                + "AND kind = 'CASH_TOP_UP'", Integer.class, source.value(), agentWallet.value()));
    }

    @Test
    void concurrentTransfersCannotSpendTheSameAgentBalanceTwice() throws Exception {
        var agent = account(AccountRole.AGENT);
        var firstCustomer = account(AccountRole.CUSTOMER);
        var secondCustomer = account(AccountRole.CUSTOMER);
        var source = wallet(agent);
        var firstDestination = wallet(firstCustomer);
        var secondDestination = wallet(secondCustomer);
        fund(source, agent, "100.00", "cash-race-source");
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> cashTopUps.transfer(
                    command(agent, firstCustomer, "race-a", "70.00")));
            var second = executor.submit(() -> cashTopUps.transfer(
                    command(agent, secondCustomer, "race-b", "70.00")));
            int completed = 0;
            int insufficient = 0;
            for (var future : List.of(first, second)) {
                try {
                    future.get(20, SECONDS);
                    completed++;
                } catch (java.util.concurrent.ExecutionException failure) {
                    if (failure.getCause() instanceof WalletPort.WalletFailure walletFailure
                            && walletFailure.error() == WalletPort.Error.INSUFFICIENT_FUNDS) {
                        insufficient++;
                    } else {
                        throw failure;
                    }
                }
            }
            assertEquals(1, completed);
            assertEquals(1, insufficient);
            var remaining = wallet.balance(source).available().amount();
            var credited = wallet.balance(firstDestination).available().amount()
                    .add(wallet.balance(secondDestination).available().amount());
            assertEquals(0, remaining.add(credited).compareTo(new BigDecimal("100.00")));
        } finally {
            executor.shutdownNow();
        }
    }

    private AccountId account(AccountRole role) {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+2010000" + PHONE_SUFFIX.incrementAndGet(), "Cash Wallet Test",
                role, VerificationLevel.BASIC));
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

    private void fund(WalletId destination, AccountId customer, String amount, String reference) {
        wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(customer, destination, egp(amount), reference,
                new Authenticated(customer, AccountRole.CUSTOMER, new CorrelationId(UUID.randomUUID()))));
    }

    private static CashTopUpCommand command(AccountId agent, AccountId customer, String key, String amount) {
        return new CashTopUpCommand(agent, customer, egp(amount), key,
                new Authenticated(agent, AccountRole.AGENT, new CorrelationId(UUID.randomUUID())));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
