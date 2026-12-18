package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WalletMovementHistoryIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(9100);
    private static final UUID CORRELATION_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private WalletPort wallet;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WalletRepository wallets;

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
    void returnsLedgerDerivedBalanceAndStableOwnerScopedCursorPages() {
        AccountId owner = account(AccountRole.CUSTOMER);
        WalletId walletId = wallet(owner);
        var actor = actor(owner, AccountRole.CUSTOMER);
        topUp(owner, walletId, "history-10", "10.00");
        topUp(owner, walletId, "history-20", "20.00");
        topUp(owner, walletId, "history-30", "30.00");

        var balance = wallet.balanceForActor(actor);
        var first = wallet.movementHistory(actor, java.util.Optional.empty(), 2);
        var next = first.nextCursor().orElseThrow();
        var second = wallet.movementHistory(actor, java.util.Optional.of(next), 2);

        assertEquals(new BigDecimal("60.00"), balance.available().amount());
        assertEquals(new BigDecimal("0.00"), balance.held().amount());
        assertEquals(2, first.items().size());
        assertEquals(1, second.items().size());
        assertNotEquals(first.items().getLast().movementId(), second.items().getFirst().movementId());
        var pageTotal = java.util.stream.Stream.concat(first.items().stream(), second.items().stream())
                .map(item -> item.availableChange().amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("60.00"), pageTotal);
        assertEquals(WalletPort.MovementKind.CARD_TOP_UP, second.items().getFirst().kind());
        assertEquals(3, jdbc.queryForObject("select count(*) from financial_movements movement "
                + "join ledger_entries entry on entry.movement_id = movement.movement_id "
                + "join ledger_accounts account on account.ledger_account_id = entry.ledger_account_id "
                + "where account.wallet_id = ? and movement.finalized = true", Integer.class, walletId.value()));
    }

    @Test
    void movementHistoryRejectsRolesThatCannotOwnWallets() {
        AccountId support = account(AccountRole.SUPPORT);
        assertEquals(WalletPort.Error.ACCOUNT_ROLE_MISMATCH,
                assertThrows(WalletPort.WalletFailure.class,
                        () -> wallet.balanceForActor(actor(support, AccountRole.SUPPORT))).error());
    }

    private AccountId account(AccountRole role) {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+2010000" + PHONE_SUFFIX.incrementAndGet(),
                "Wallet History Test", role, VerificationLevel.BASIC));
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

    private void topUp(AccountId owner, WalletId walletId, String reference, String amount) {
        wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(owner, walletId, egp(amount), reference,
                actor(owner, AccountRole.CUSTOMER)));
    }

    private static Authenticated actor(AccountId id, AccountRole role) {
        return new Authenticated(id, role, new CorrelationId(CORRELATION_ID));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), EGP);
    }
}
