package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import com.paylink.paylink.wallet.api.WalletPort.CardFundingStatus;
import com.paylink.paylink.wallet.api.WalletPort.CardTopUpCommand;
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

    @Test
    void persistsFundingIntentAndRecoversConfirmedPostingWithoutCreatingCreditForUnknown() {
        var customer = account(AccountRole.CUSTOMER);
        var walletId = wallet(customer);
        var intent = new CardTopUpCommand(customer, egp("33.00"), "card-key-1", "merchant-ref-recovery",
                "a".repeat(64), actor(customer, AccountRole.CUSTOMER));

        var reservation = wallet.reserveCardTopUp(intent);
        var replay = wallet.reserveCardTopUp(new CardTopUpCommand(customer, egp("33.00"), "card-key-1",
                "unused-random-reference", "a".repeat(64), actor(customer, AccountRole.CUSTOMER)));
        assertFalse(replay.created());
        assertEquals(reservation.topUpId(), replay.topUpId());
        assertEquals(reservation.merchantReference(), replay.merchantReference());
        assertEquals(CardFundingStatus.PENDING, replay.status());
        assertEquals(egp("0.00"), wallet.balance(walletId).available());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM financial_movements WHERE top_up_id = ?",
                Integer.class, reservation.topUpId()));

        wallet.recordCardTopUpOutcome(reservation.merchantReference(), CardFundingStatus.UNKNOWN,
                actor(customer, AccountRole.CUSTOMER));
        assertEquals(CardFundingStatus.UNKNOWN, wallet.reserveCardTopUp(intent).status());
        assertEquals(egp("0.00"), wallet.balance(walletId).available());

        var confirmed = wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(customer, walletId,
                egp("33.00"), reservation.merchantReference(), "provider-txn-recovery",
                actor(customer, AccountRole.CUSTOMER)));
        assertEquals(egp("33.00"), wallet.balance(walletId).available());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM top_ups WHERE top_up_id = ? "
                + "AND status = 'CONFIRMED' AND provider_transaction_reference = ?", Integer.class,
                reservation.topUpId(), "provider-txn-recovery"));
        assertTrue(wallet.creditConfirmedCardTopUp(new ConfirmedCardTopUpCommand(customer, walletId,
                egp("33.00"), reservation.merchantReference(), "provider-txn-recovery",
                actor(customer, AccountRole.CUSTOMER))).replay());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM financial_movements WHERE top_up_id = ?",
                Integer.class, confirmed.topUpId()));

        assertEquals(WalletPort.Error.OPERATION_CONFLICT,
                assertThrows(WalletPort.WalletFailure.class, () -> wallet.reserveCardTopUp(
                        new CardTopUpCommand(customer, egp("34.00"), "card-key-1", "other-reference",
                                "a".repeat(64),
                                actor(customer, AccountRole.CUSTOMER)))).error());
        assertEquals(WalletPort.Error.OPERATION_CONFLICT,
                assertThrows(WalletPort.WalletFailure.class, () -> wallet.reserveCardTopUp(
                        new CardTopUpCommand(customer, egp("33.00"), "card-key-1", "other-reference",
                                "b".repeat(64),
                                actor(customer, AccountRole.CUSTOMER)))).error());
    }

    @Test
    void concurrentSameKeyReservationsConvergeToOneDurableIntent() throws Exception {
        var customer = account(AccountRole.CUSTOMER);
        var walletId = wallet(customer);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var tasks = java.util.stream.IntStream.range(0, 2).mapToObj(index -> executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("concurrent reservation start timed out");
                }
                return wallet.reserveCardTopUp(new CardTopUpCommand(customer, egp("18.00"), "same-card-key",
                        "merchant-race-" + index, "b".repeat(64), actor(customer, AccountRole.CUSTOMER)));
            })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            var first = tasks.get(0).get(10, TimeUnit.SECONDS);
            var second = tasks.get(1).get(10, TimeUnit.SECONDS);
            assertEquals(first.topUpId(), second.topUpId());
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM top_ups WHERE destination_wallet_id = ? "
                    + "AND idempotency_key = ?", Integer.class, walletId.value(), "same-card-key"));
        }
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
                actor(customer, actorRole));
    }

    private static Authenticated actor(AccountId account, AccountRole role) {
        return new Authenticated(account, role, new CorrelationId(UUID.randomUUID()));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
