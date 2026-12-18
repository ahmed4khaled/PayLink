package com.paylink.paylink.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.SQLException;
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
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.CaptureCommand;
import com.paylink.paylink.wallet.api.WalletPort.CommissionPosting;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.OperationKey;
import com.paylink.paylink.wallet.api.WalletPort.ReleaseCommand;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WalletTransactionBoundaryIT {
    private static final Currency EGP = Currency.getInstance("EGP");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(9300);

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
    void paymentPostingsRejectCallsWithoutCallerTransactionBeforeFinancialEffects() {
        assertTrue(AopUtils.isAopProxy(wallet), "WalletPort must be invoked through its Spring transaction proxy");

        var agent = account(AccountRole.AGENT);
        var walletId = wallet(agent);
        seedFunds(walletId, "500.00");
        var actor = actor(agent, AccountRole.AGENT);

        var holdPayment = payment(agent, walletId, "tx-required-hold");
        var capturePayment = payment(agent, walletId, "tx-required-capture");
        var releasePayment = payment(agent, walletId, "tx-required-release");
        var commissionPayment = payment(agent, walletId, "tx-required-commission");
        var captureHold = createHold(agent, walletId, capturePayment, actor, "setup-capture");
        var releaseHold = createHold(agent, walletId, releasePayment, actor, "setup-release");

        int auditCount = walletAuditCount();
        int holdEntries = ledgerEntryCount(holdPayment);
        int captureEntries = ledgerEntryCount(capturePayment);
        int releaseEntries = ledgerEntryCount(releasePayment);
        int commissionEntries = ledgerEntryCount(commissionPayment);
        assertThrows(IllegalTransactionStateException.class,
                () -> wallet.hold(hold(agent, walletId, holdPayment, actor, "missing-hold-tx")));
        assertThrows(IllegalTransactionStateException.class,
                () -> wallet.capture(new CaptureCommand(capturePayment, captureHold,
                        new OperationKey("missing-capture-tx"), actor)));
        assertThrows(IllegalTransactionStateException.class,
                () -> wallet.release(new ReleaseCommand(releasePayment, releaseHold,
                        new OperationKey("missing-release-tx"), actor)));
        assertThrows(IllegalTransactionStateException.class,
                () -> wallet.creditCommission(new CommissionPosting(commissionPayment, agent, walletId,
                        egp("2.50"), new OperationKey("missing-commission-tx"), actor)));

        assertEquals(0, movementCount(holdPayment));
        assertEquals(1, movementCount(capturePayment));
        assertEquals(1, movementCount(releasePayment));
        assertEquals(0, movementCount(commissionPayment));
        assertEquals(holdEntries, ledgerEntryCount(holdPayment));
        assertEquals(captureEntries, ledgerEntryCount(capturePayment));
        assertEquals(releaseEntries, ledgerEntryCount(releasePayment));
        assertEquals(commissionEntries, ledgerEntryCount(commissionPayment));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM commission_awards WHERE payment_id = ?",
                Integer.class, commissionPayment.value()));
        assertEquals(auditCount, walletAuditCount());
    }

    @Test
    void callerRollbackRemovesHoldCaptureReleaseCommissionAndAuditTogether() {
        var agent = account(AccountRole.AGENT);
        var walletId = wallet(agent);
        seedFunds(walletId, "500.00");
        var actor = actor(agent, AccountRole.AGENT);

        var holdPayment = payment(agent, walletId, "tx-rollback-hold");
        var balanceBeforeHold = wallet.balance(walletId);
        int auditFactsBeforeHoldRollback = walletAuditCount();
        var transaction = transaction();
        transaction.executeWithoutResult(status -> {
            wallet.hold(hold(agent, walletId, holdPayment, actor, "rollback-hold"));
            status.setRollbackOnly();
        });
        assertEquals(0, movementCount(holdPayment));
        assertEquals(0, ledgerEntryCount(holdPayment));
        assertEquals(balanceBeforeHold, wallet.balance(walletId));
        assertEquals(0, walletAuditCount(holdPayment));
        assertEquals(auditFactsBeforeHoldRollback, walletAuditCount());

        var capturePayment = payment(agent, walletId, "tx-rollback-capture");
        var captureHold = createHold(agent, walletId, capturePayment, actor, "committed-capture-hold");
        int captureAuditBefore = walletAuditCount(capturePayment);
        int auditFactsBeforeCaptureRollback = walletAuditCount();
        transaction.executeWithoutResult(status -> {
            wallet.capture(new CaptureCommand(capturePayment, captureHold,
                    new OperationKey("rollback-capture"), actor));
            wallet.creditCommission(new CommissionPosting(capturePayment, agent, walletId, egp("2.50"),
                    new OperationKey("rollback-commission"), actor));
            status.setRollbackOnly();
        });
        assertEquals(1, movementCount(capturePayment));
        assertEquals(3, ledgerEntryCount(capturePayment));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'CAPTURE'",
                capturePayment));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM commission_awards WHERE payment_id = ?",
                Integer.class, capturePayment.value()));
        assertEquals(captureAuditBefore, walletAuditCount(capturePayment));
        assertEquals(auditFactsBeforeCaptureRollback, walletAuditCount());

        var releasePayment = payment(agent, walletId, "tx-rollback-release");
        var releaseHold = createHold(agent, walletId, releasePayment, actor, "committed-release-hold");
        int releaseAuditBefore = walletAuditCount(releasePayment);
        int auditFactsBeforeReleaseRollback = walletAuditCount();
        transaction.executeWithoutResult(status -> {
            wallet.release(new ReleaseCommand(releasePayment, releaseHold,
                    new OperationKey("rollback-release"), actor));
            status.setRollbackOnly();
        });
        assertEquals(1, movementCount(releasePayment));
        assertEquals(3, ledgerEntryCount(releasePayment));
        assertEquals(0, count("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = 'RELEASE'",
                releasePayment));
        assertEquals(releaseAuditBefore, walletAuditCount(releasePayment));
        assertEquals(auditFactsBeforeReleaseRollback, walletAuditCount());
    }

    @Test
    void auditFailureRollsBackFinancialPosting() {
        var agent = account(AccountRole.AGENT);
        var walletId = wallet(agent);
        seedFunds(walletId, "100.00");
        var payment = payment(agent, walletId, "tx-audit-failure");
        int auditFactsBeforeFailure = walletAuditCount();
        createWalletAuditFailureTrigger();
        RuntimeException failure;
        try {
            failure = assertThrows(RuntimeException.class, () -> transaction().executeWithoutResult(status ->
                    wallet.hold(hold(agent, walletId, payment, actor(agent, AccountRole.AGENT), "audit-failure"))));
        } finally {
            dropWalletAuditFailureTrigger();
        }
        assertTrue(causeChainContainsMessage(failure, "forced wallet audit failure"),
                () -> "Expected the Wallet audit trigger failure; cause chain: " + causeChain(failure));
        assertTrue(causeChainContainsSqlState(failure, "P0001"),
                () -> "Expected PostgreSQL SQLSTATE P0001; cause chain: " + causeChain(failure));
        assertEquals(0, movementCount(payment));
        assertEquals(0, ledgerEntryCount(payment));
        assertEquals(0, walletAuditCount(payment));
        assertEquals(auditFactsBeforeFailure, walletAuditCount());
        assertEquals(egp("100.00"), wallet.balance(walletId).available());
        assertEquals(egp("0.00"), wallet.balance(walletId).held());
    }

    @Test
    void validPostingsAndIdempotentReplaysSucceedInsideCallerTransaction() {
        var agent = account(AccountRole.AGENT);
        var walletId = wallet(agent);
        seedFunds(walletId, "100.00");
        var payment = payment(agent, walletId, "tx-valid-calls");
        var actor = actor(agent, AccountRole.AGENT);
        var transaction = transaction();

        var held = transaction.execute(status -> assertInstanceOf(Held.class,
                wallet.hold(hold(agent, walletId, payment, actor, "valid-hold"))));
        assertEquals(held, transaction.execute(status ->
                assertInstanceOf(Held.class, wallet.hold(hold(agent, walletId, payment, actor, "valid-hold")))));

        var capture = new CaptureCommand(payment, held.holdId(), new OperationKey("valid-capture"), actor);
        var captureResult = transaction.execute(status -> wallet.capture(capture));
        assertEquals(captureResult, transaction.execute(status -> wallet.capture(capture)));

        var commission = new CommissionPosting(payment, agent, walletId, egp("2.50"),
                new OperationKey("valid-commission"), actor);
        var commissionResult = transaction.execute(status -> wallet.creditCommission(commission));
        assertEquals(commissionResult, transaction.execute(status -> wallet.creditCommission(commission)));

        assertEquals(1, movementCount(payment, "HOLD"));
        assertEquals(1, movementCount(payment, "CAPTURE"));
        assertEquals(1, movementCount(payment, "COMMISSION"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM commission_awards WHERE payment_id = ?",
                Integer.class, payment.value()));
    }

    private AccountId account(AccountRole role) {
        var id = new AccountId(UUID.randomUUID());
        accounts.saveAndFlush(new AccountEntity(id, "+2010000" + PHONE_SUFFIX.incrementAndGet(), "Wallet Tx Test",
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
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'Wallet Tx Test')",
                biller, "wallet-tx-" + biller);
        jdbc.update("INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
                + "VALUES (?, ?, 'ELECTRIC', 'Electric')", service, biller);
        jdbc.update("""
                INSERT INTO payment_quotes (quote_id, payer_account_id, service_id, biller_id, biller_code,
                    provider_service_code, subscriber_fields, principal, fee, total, pricing_business_date,
                    pricing_evidence_ref, inquiry_evidence_ref, expires_at)
                VALUES (?, ?, ?, ?, ?, 'ELECTRIC', '{"meter":"test"}', 50.00, 2.50, 52.50,
                    CURRENT_DATE, 'pricing', 'inquiry', CURRENT_TIMESTAMP + INTERVAL '5 minutes')
                """, quote, payer.value(), service, biller, "wallet-tx-" + biller);
        jdbc.update("""
                INSERT INTO payments (payment_id, public_reference, payer_account_id, payer_wallet_id,
                    quote_id, biller_id, idempotency_key, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'INITIATED')
                """, payment, payment.toString(), payer.value(), walletId.value(), quote, biller, key);
        return new PaymentId(payment);
    }

    private HoldId createHold(AccountId payer, WalletId walletId, PaymentId paymentId,
            Authenticated actor, String key) {
        var held = transaction().execute(status ->
                assertInstanceOf(Held.class, wallet.hold(hold(payer, walletId, paymentId, actor, key))));
        return held.holdId();
    }

    private void seedFunds(WalletId walletId, String amountValue) {
        var clearing = ledgerAccounts.saveAndFlush(new LedgerAccountEntity(UUID.randomUUID(), null,
                LedgerAccountEntity.Kind.CARD_CLEARING, "TX_TEST_CLEARING." + UUID.randomUUID()));
        var available = ledgerAccounts.findByWalletIdAndKind(walletId.value(), LedgerAccountEntity.Kind.AVAILABLE)
                .orElseThrow();
        var movement = UUID.randomUUID();
        var amount = new BigDecimal(amountValue);
        transaction().executeWithoutResult(status -> {
            jdbc.update("INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, "
                    + "status) VALUES (?, ?, 'CARD_TOP_UP', ?, ?, 'CONFIRMED')",
                    UUID.randomUUID(), walletId.value(), "tx-seed-" + movement, amount);
            var topUpId = jdbc.queryForObject("SELECT top_up_id FROM top_ups WHERE merchant_reference = ?",
                    UUID.class, "tx-seed-" + movement);
            jdbc.update("INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id) "
                    + "VALUES (?, ?, ?, 'CARD_TOP_UP', ?)", movement, "tx-seed:" + movement, walletId.value(),
                    topUpId);
            jdbc.update("INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount) "
                    + "VALUES (?, 1, ?, ?), (?, 2, ?, ?)", movement, clearing.id(), amount.negate(),
                    movement, available.id(), amount);
            jdbc.update("UPDATE financial_movements SET finalized = true WHERE movement_id = ?", movement);
        });
    }

    private int movementCount(PaymentId payment) {
        return count("SELECT count(*) FROM financial_movements WHERE payment_id = ?", payment);
    }

    private int movementCount(PaymentId payment, String kind) {
        return jdbc.queryForObject("SELECT count(*) FROM financial_movements WHERE payment_id = ? AND kind = ?",
                Integer.class, payment.value(), kind);
    }

    private int ledgerEntryCount(PaymentId payment) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE movement_id IN "
                + "(SELECT movement_id FROM financial_movements WHERE payment_id = ?)", Integer.class, payment.value());
    }

    private int count(String sql, PaymentId payment) {
        return jdbc.queryForObject(sql, Integer.class, payment.value());
    }

    private int walletAuditCount() {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET'",
                Integer.class);
    }

    private int walletAuditCount(PaymentId payment) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log_entries WHERE source_module = 'WALLET' "
                + "AND object_reference IN (SELECT movement_id::text FROM financial_movements WHERE payment_id = ?)",
                Integer.class, payment.value());
    }

    private static boolean causeChainContainsMessage(Throwable failure, String message) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(message)) {
                return true;
            }
        }
        return false;
    }

    private static boolean causeChainContainsSqlState(Throwable failure, String sqlState) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && sqlState.equals(sqlException.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private static String causeChain(Throwable failure) {
        var chain = new StringBuilder();
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (!chain.isEmpty()) {
                chain.append(" -> ");
            }
            chain.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
        }
        return chain.toString();
    }

    private void createWalletAuditFailureTrigger() {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION reject_wallet_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.source_module = 'WALLET' THEN
                        RAISE EXCEPTION 'forced wallet audit failure';
                    END IF;
                    RETURN NEW;
                END
                $$""");
        jdbc.execute("CREATE TRIGGER reject_wallet_audit_before_insert BEFORE INSERT ON audit_log_entries "
                + "FOR EACH ROW EXECUTE FUNCTION reject_wallet_audit()");
    }

    private void dropWalletAuditFailureTrigger() {
        jdbc.execute("DROP TRIGGER IF EXISTS reject_wallet_audit_before_insert ON audit_log_entries");
        jdbc.execute("DROP FUNCTION IF EXISTS reject_wallet_audit()");
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private static HoldCommand hold(AccountId payer, WalletId walletId, PaymentId paymentId, Authenticated actor,
            String key) {
        return new HoldCommand(payer, walletId, paymentId, "wallet-test-biller", egp("50.00"), egp("2.50"),
                new OperationKey(key), actor);
    }

    private static Authenticated actor(AccountId account, AccountRole role) {
        return new Authenticated(account, role, new CorrelationId(UUID.randomUUID()));
    }

    private static Money egp(String value) {
        return new Money(new BigDecimal(value), EGP);
    }
}
