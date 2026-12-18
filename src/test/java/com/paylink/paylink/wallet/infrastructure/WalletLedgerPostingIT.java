package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.accounts.infrastructure.AccountEntity;
import com.paylink.paylink.accounts.infrastructure.AccountRepository;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.CommissionPosting;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.InsufficientFunds;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;
import com.paylink.paylink.wallet.api.WalletPort.ReleaseCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WalletLedgerPostingIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(8500);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired private WalletPort wallet;
    @Autowired private AccountRepository accounts;
    @Autowired private WalletRepository wallets;
    @Autowired private LedgerAccountRepository ledgerAccounts;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void holdsCapturesAndAwardsCommissionOnceWithBalancedLedgerMovements() {
        var payer = account(AccountRole.AGENT);
        var walletId = wallet(payer);
        var paymentId = payment(payer, walletId, "wallet-capture");
        seedFunds(walletId, "100.00");
        var actor = actor(payer, AccountRole.AGENT);
        var holdCommand = hold(payer, walletId, paymentId, actor, "hold-capture");

        var held = assertInstanceOf(Held.class, inTransaction(() -> wallet.hold(holdCommand)));
        var heldReplay = assertInstanceOf(Held.class, inTransaction(() -> wallet.hold(holdCommand)));
        assertEquals(held.holdId(), heldReplay.holdId());
        assertEquals(egp("47.50"), wallet.balance(walletId).available());
        assertEquals(egp("52.50"), wallet.balance(walletId).held());

        var capture = new CaptureCommand(paymentId, held.holdId(), new OperationKey("capture-once"), actor);
        var captured = inTransaction(() -> wallet.capture(capture));
        assertEquals(captured, inTransaction(() -> wallet.capture(capture)));
        assertEquals(egp("47.50"), wallet.balance(walletId).available());
        assertEquals(egp("0.00"), wallet.balance(walletId).held());

        var award = new CommissionPosting(paymentId, payer, walletId, egp("2.50"),
                new OperationKey("commission-once"), actor);
        var credited = inTransaction(() -> wallet.creditCommission(award));
        assertEquals(credited, inTransaction(() -> wallet.creditCommission(award)));
        assertEquals(egp("50.00"), wallet.balance(walletId).available());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM commission_awards WHERE payment_id = ?",
                Integer.class, paymentId.value()));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE movement_id IN "
                + "(SELECT movement_id FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE')",
                Integer.class, paymentId.value()));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE movement_id IN "
                + "(SELECT movement_id FROM financial_movements WHERE payment_id = ? AND kind = 'COMMISSION')",
                Integer.class, paymentId.value()));
    }

    @Test
    void existingBillerCaptureDoesNotWaitForUnrelatedFeeAccountWriter() throws Exception {
        var payer = account(AccountRole.CUSTOMER);
        var walletId = wallet(payer);
        var actor = actor(payer, AccountRole.CUSTOMER);
        seedFunds(walletId, "105.00");
        for (int i = 0; i < 2; i++) {
            var key = "parallel-fee-" + i;
            var paymentId = payment(payer, walletId, key);
            var held = assertInstanceOf(Held.class, inTransaction(() ->
                    wallet.hold(hold(payer, walletId, paymentId, actor, key))));
            var capture = new CaptureCommand(paymentId, held.holdId(), new OperationKey("capture-" + key), actor);
            if (i == 0) {
                inTransaction(() -> wallet.capture(capture));
                continue;
            }
            captureWhileFeeAccountIsLocked(capture);
        }
        assertEquals(egp("0.00"), wallet.balance(walletId).held());
        assertEquals(egp("0.00"), wallet.balance(walletId).available());
    }

    private void captureWhileFeeAccountIsLocked(CaptureCommand capture) {
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            inTransaction(() -> {
                ledgerAccounts.lockSystemAccount("FEE_INCOME").orElseThrow();
                var other = executor.submit(() -> inTransaction(() -> {
                    jdbc.execute("SET LOCAL lock_timeout = '1s'");
                    return wallet.capture(capture);
                }));
                try {
                    return other.get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("Independent posting blocked", failure);
                }
            });
        }
    }

    @Test
    void releasesHeldFundsAndReturnsInsufficientFundsWithoutPosting() {
        var payer = account(AccountRole.CUSTOMER);
        var walletId = wallet(payer);
        var paymentId = payment(payer, walletId, "wallet-release");
        seedFunds(walletId, "20.00");
        var actor = actor(payer, AccountRole.CUSTOMER);
        var insufficient = inTransaction(() -> wallet.hold(hold(payer, walletId, paymentId, actor, "too-large")));
        assertInstanceOf(InsufficientFunds.class, insufficient);
        assertEquals(egp("20.00"), wallet.balance(walletId).available());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM financial_movements WHERE payment_id = ?",
                Integer.class, paymentId.value()));

        seedFunds(walletId, "40.00");
        var held = assertInstanceOf(Held.class,
                inTransaction(() -> wallet.hold(hold(payer, walletId, paymentId, actor, "hold-release"))));
        var release = new ReleaseCommand(paymentId, held.holdId(), new OperationKey("release-once"), actor);
        var released = inTransaction(() -> wallet.release(release));
        assertEquals(released, inTransaction(() -> wallet.release(release)));
        assertEquals(egp("60.00"), wallet.balance(walletId).available());
        assertEquals(egp("0.00"), wallet.balance(walletId).held());
        assertEquals(WalletPort.Error.HOLD_ALREADY_DISPOSED,
                assertThrows(WalletPort.WalletFailure.class, () -> inTransaction(() -> wallet.capture(
                        new CaptureCommand(paymentId, held.holdId(), new OperationKey("late-capture"), actor))))
                        .error());
    }

    @Test
    void findsOriginalHoldAfterCommitCaptureAndReleaseWithoutSideEffects() {
        var payer = account(AccountRole.CUSTOMER);
        var walletId = wallet(payer);
        seedFunds(walletId, "200.00");
        var actor = actor(payer, AccountRole.CUSTOMER);
        var capturedPayment = payment(payer, walletId, "lookup-captured");
        var releasedPayment = payment(payer, walletId, "lookup-released");
        var missingPayment = payment(payer, walletId, "lookup-missing");

        var capturedHold = assertInstanceOf(Held.class,
                inTransaction(() -> wallet.hold(hold(payer, walletId, capturedPayment, actor, "lookup-hold-1"))));
        var releasedHold = assertInstanceOf(Held.class,
                inTransaction(() -> wallet.hold(hold(payer, walletId, releasedPayment, actor, "lookup-hold-2"))));

        assertEquals(java.util.Optional.empty(), wallet.findHoldByPaymentId(missingPayment));
        assertEquals(java.util.Optional.of(capturedHold.holdId()), wallet.findHoldByPaymentId(capturedPayment));
        assertEquals(java.util.Optional.of(releasedHold.holdId()), inTransaction(
                () -> wallet.findHoldByPaymentId(releasedPayment)));
        var movementsBeforeRead = jdbc.queryForObject("SELECT count(*) FROM financial_movements", Integer.class);
        var entriesBeforeRead = jdbc.queryForObject("SELECT count(*) FROM ledger_entries", Integer.class);
        var auditsBeforeRead = jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET'",
                Integer.class);
        var balancesBeforeRead = wallet.balance(walletId);

        assertEquals(java.util.Optional.of(capturedHold.holdId()), inTransaction(
                () -> wallet.findHoldByPaymentId(capturedPayment)));
        assertEquals(java.util.Optional.of(releasedHold.holdId()), wallet.findHoldByPaymentId(releasedPayment));
        assertEquals(movementsBeforeRead,
                jdbc.queryForObject("SELECT count(*) FROM financial_movements", Integer.class));
        assertEquals(entriesBeforeRead, jdbc.queryForObject("SELECT count(*) FROM ledger_entries", Integer.class));
        assertEquals(auditsBeforeRead, jdbc.queryForObject(
                "SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET'", Integer.class));
        assertEquals(balancesBeforeRead, wallet.balance(walletId));

        inTransaction(() -> wallet.capture(new CaptureCommand(capturedPayment, capturedHold.holdId(),
                new OperationKey("lookup-capture"), actor)));
        inTransaction(() -> wallet.release(new ReleaseCommand(releasedPayment, releasedHold.holdId(),
                new OperationKey("lookup-release"), actor)));
        assertEquals(java.util.Optional.of(capturedHold.holdId()), wallet.findHoldByPaymentId(capturedPayment));
        assertEquals(java.util.Optional.of(releasedHold.holdId()), wallet.findHoldByPaymentId(releasedPayment));
    }

    private AccountId account(AccountRole role) {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+2010000" + PHONE_SUFFIX.incrementAndGet(), "Wallet Test",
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

    private PaymentId payment(AccountId payer, WalletId walletId, String key) {
        var biller = UUID.randomUUID();
        var service = UUID.randomUUID();
        var quote = UUID.randomUUID();
        var payment = UUID.randomUUID();
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'Wallet Test')",
                biller, "wallet-" + biller);
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, 'ELECTRIC', 'Electric')", service, biller);
        jdbc.update("""
                INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code,
                    provider_service_code, subscriber_fields, principal, fee, total, pricing_business_date,
                    pricing_evidence_ref, inquiry_evidence_ref, expires_at)
                VALUES (?, ?, ?, ?, ?, 'ELECTRIC', '{"meter":"test"}', 50.00, 2.50, 52.50,
                    CURRENT_DATE, 'pricing', 'inquiry', CURRENT_TIMESTAMP + INTERVAL '5 minutes')
                """, quote, payer.value(), service, biller, "wallet-" + biller);
        jdbc.update("""
                INSERT INTO payments (payment_id, public_reference, payer_account_id, payer_wallet_id,
                    quote_id, biller_id, idempotency_key, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'INITIATED')
                """, payment, payment.toString(), payer.value(), walletId.value(), quote, biller, key);
        return new PaymentId(payment);
    }

    private void seedFunds(WalletId walletId, String amountValue) {
        var clearing = ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null,
                LedgerAccountEntity.Kind.CARD_CLEARING, "TEST_CLEARING." + UUID.randomUUID()));
        var available = ledgerAccounts.findByWalletIdAndKind(walletId.value(), LedgerAccountEntity.Kind.AVAILABLE)
                .orElseThrow();
        var topUp = UUID.randomUUID();
        var movement = UUID.randomUUID();
        var amount = new BigDecimal(amountValue);
        var transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, "
                    + "status) VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')", topUp, walletId.value(),
                    "seed-" + topUp, amount);
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movement, "seed:" + movement, walletId.value(), topUp);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movement, clearing.id(), amount.negate(),
                    movement, available.id(), amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movement);
        });
    }

    private <T> T inTransaction(Supplier<T> action) {
        return new TransactionTemplate(transactionManager).execute(status -> action.get());
    }

    private static HoldCommand hold(AccountId payer, WalletId wallet, PaymentId payment, Authenticated actor,
            String key) {
        return new HoldCommand(payer, wallet, payment, "wallet-biller", egp("50.00"), egp("2.50"),
                new OperationKey(key), actor);
    }

    private static Authenticated actor(AccountId account, AccountRole role) {
        return new Authenticated(account, role, new CorrelationId(UUID.randomUUID()));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
