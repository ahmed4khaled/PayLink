package com.paylink.paylink.payments.domain;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.accounts.api.AccountPort;
import com.paylink.paylink.accounts.application.AccountBlockManagementService;
import com.paylink.paylink.shared.AccountIdentity.AccountId;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import com.paylink.paylink.accounts.api.AccountPort.AccountSnapshot;
import com.paylink.paylink.accounts.api.AccountPort.AccountView;
import com.paylink.paylink.accounts.api.AccountPort.AdmissionBlockStatus;
import com.paylink.paylink.accounts.api.AccountPort.VerificationLevel;
import com.paylink.paylink.audit.api.AuditPort.AuditFact;
import com.paylink.paylink.audit.api.AuditPort.AuditId;
import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.fraud.api.FraudPort;
import com.paylink.paylink.fraud.api.FraudPort.Approved;
import com.paylink.paylink.fraud.api.FraudPort.AttemptContext;
import com.paylink.paylink.fraud.api.FraudPort.AttemptSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.LimitSnapshot;
import com.paylink.paylink.fraud.api.FraudPort.Rejected;
import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.BillerResult;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderEvidence;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.payments.api.PaymentUseCases;
import com.paylink.paylink.payments.api.PaymentUseCases.Error;
import com.paylink.paylink.payments.api.PaymentUseCases.OfferedQuote;
import com.paylink.paylink.payments.api.PaymentUseCases.PayCommand;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentFailure;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentView;
import com.paylink.paylink.payments.api.PaymentUseCases.QuoteId;
import com.paylink.paylink.payments.domain.PaymentApplication.AcceptedQuote;
import com.paylink.paylink.payments.domain.PaymentApplication.Payments;
import com.paylink.paylink.payments.domain.PaymentApplication.SavedPayment;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import com.paylink.paylink.shared.ContractIds.PaymentId;
import com.paylink.paylink.shared.ContractIds.WalletId;
import com.paylink.paylink.shared.Money;
import com.paylink.paylink.wallet.api.WalletPort;
import com.paylink.paylink.wallet.api.WalletPort.Held;
import com.paylink.paylink.wallet.api.WalletPort.HoldCommand;
import com.paylink.paylink.wallet.api.WalletPort.HoldId;
import com.paylink.paylink.wallet.api.WalletPort.InsufficientFunds;
import com.paylink.paylink.wallet.api.WalletPort.MovementRef;
import org.junit.jupiter.api.Test;

class PaymentIdempotencyTests {
    private static final Effects ONE_PAYMENT = new Effects(1, 1, 1, 1, 1, 1, 1, 1, 2);

    @Test
    void completesOnePayment() {
        var fixture = new Fixture();
        var result = fixture.pay();

        assertEquals(PaymentState.COMPLETED, result.state());
        assertEquals(egp("350.00"), result.principal());
        assertEquals(egp("2.50"), result.fee());
        assertEquals(egp("352.50"), result.total());
        assertEquals(Optional.of("PAID"), result.resultCode());
        assertEquals(Optional.of("receipt:" + result.reference().value()), result.receiptReference());
        assertEquals(List.of(result), fixture.payments.values().stream().map(SavedPayment::view).toList());
        assertEquals(ONE_PAYMENT, fixture.effects());
        assertEquals(egp("647.50"), fixture.available());
        var order = inOrder(fixture.wallet, fixture.biller);
        order.verify(fixture.wallet).hold(any());
        order.verify(fixture.biller).submit(any());
        order.verify(fixture.wallet).capture(any());
    }

    @Test
    void identicalReplayReturnsOriginalResultAndChargesOnce() {
        var fixture = new Fixture();
        var first = fixture.pay();
        var replay = fixture.pay();

        assertAll("HC-01: identical payment replay",
                () -> assertEquals(first.reference(), replay.reference(), "same payment reference"),
                () -> assertEquals(PaymentState.COMPLETED, first.state(), "original payment completed"),
                () -> assertEquals(first, replay, "same recorded successful result"),
                () -> assertEquals(ONE_PAYMENT, fixture.effects(), "one logical payment and one set of effects"),
                () -> assertEquals(egp("647.50"), fixture.available(), "reserve the total once"));
    }

    @Test
    void samePayerAndKeyWithDifferentQuoteConflicts() {
        var fixture = new Fixture();
        fixture.pay();
        var differentQuote = fixture.quoteFor(fixture.payer);

        assertAll(
                () -> {
                    var failure = assertThrows(PaymentFailure.class,
                            () -> fixture.application.pay(differentQuote, fixture.payer));
                    assertEquals(Error.IDEMPOTENCY_CONFLICT, failure.error());
                },
                () -> assertEquals(ONE_PAYMENT, fixture.effects()),
                () -> assertEquals(egp("647.50"), fixture.available()));
    }

    @Test
    void differentPayersCanUseTheSameKeyWithTheirOwnQuotesAndWallets() {
        var fixture = new Fixture();
        var first = fixture.pay();
        var otherWallet = new WalletId(UUID.randomUUID());
        var other = fixture.addCustomer(otherWallet);

        var forbidden = assertThrows(PaymentFailure.class, () -> fixture.application.pay(fixture.command, other));
        assertEquals(Error.FORBIDDEN, forbidden.error());
        assertEquals(ONE_PAYMENT, fixture.effects());

        var second = fixture.application.pay(fixture.quoteFor(other), other);

        assertEquals(PaymentState.COMPLETED, second.state());
        assertNotEquals(first.reference(), second.reference());
        assertEquals(new Effects(2, 2, 2, 2, 2, 2, 2, 2, 4), fixture.effects());
        assertEquals(egp("647.50"), fixture.available());
        assertEquals(egp("647.50"), fixture.balances.get(otherWallet));
    }

    @Test
    void identicalReplayReturnsSavedResultAfterQuoteExpires() {
        var fixture = new Fixture();
        var first = fixture.pay();
        when(fixture.clock.instant()).thenReturn(Fixture.NOW.plusSeconds(301));

        assertAll(
                () -> assertEquals(first, assertDoesNotThrow(fixture::pay)),
                () -> assertEquals(1, fixture.quoteReads),
                () -> assertEquals(ONE_PAYMENT, fixture.effects()));
    }

    @Test
    void identicalReplayReturnsSavedRejectionWithoutReadmission() {
        var fixture = new Fixture();
        when(fixture.fraud.evaluate(any())).thenReturn(new Rejected("LIMIT_EXCEEDED", Optional.empty()));
        var first = fixture.pay();
        var replay = fixture.pay();

        assertAll(
                () -> assertEquals(PaymentState.REJECTED, first.state()),
                () -> assertEquals(Optional.of("LIMIT_EXCEEDED"), first.resultCode()),
                () -> assertEquals(first, replay),
                () -> assertEquals(new Effects(1, 1, 1, 0, 0, 0, 0, 0, 0), fixture.effects()),
                () -> assertEquals(egp("1000.00"), fixture.available()));
    }

    @Test
    void blockedAccountRejectsAdmissionWithoutRecordingVelocityAttemptAndReplayIsIdempotent() {
        var fixture = new Fixture();
        when(fixture.accounts.lockForAdmission(fixture.payer.accountId())).thenReturn(new AccountSnapshot(
                new AccountView(fixture.payer.accountId(), fixture.payer.role(), VerificationLevel.BASIC,
                        Optional.of(fixture.payerWallet)),
                AdmissionBlockStatus.BLOCKED));

        var first = fixture.pay();
        var replay = fixture.pay();

        assertAll("D27 blocked admission and payer-scoped idempotent replay",
                () -> assertEquals(PaymentState.REJECTED, first.state()),
                () -> assertEquals(Optional.of("ACCOUNT_BLOCKED"), first.resultCode()),
                () -> assertEquals(first, replay),
                () -> assertEquals(new Effects(1, 0, 0, 0, 0, 0, 0, 0, 0), fixture.effects()),
                () -> assertEquals(egp("1000.00"), fixture.available()));
    }

    @Test
    void velocityRejectionCreatesAnAccountsOwnedBlockUsingTheAttemptWindow() {
        var fixture = new Fixture();
        var expiry = Fixture.NOW.plusSeconds(600);
        when(fixture.fraud.evaluate(any())).thenReturn(new Rejected("VELOCITY_LIMIT_EXCEEDED",
                Optional.of(expiry)));

        var result = fixture.pay();

        assertEquals(Optional.of("VELOCITY_LIMIT_EXCEEDED"), result.resultCode());
        verify(fixture.accountBlocks).createVelocityBlock(eq(fixture.payer.accountId().value()),
                eq(Fixture.NOW), eq(expiry), any(UUID.class), eq(fixture.payer));
        assertEquals(1, fixture.effects().attempts());
        assertEquals(0, fixture.effects().holds());
        assertEquals(0, fixture.effects().submissions());
    }

    @Test
    void concurrentSamePayerAndKeyRequestsShareOnePaymentAfterTheAdmissionLock() throws Exception {
        var fixture = new Fixture();
        var simultaneousInitialReads = new CyclicBarrier(2);
        var firstPaymentFinished = new CountDownLatch(1);
        var initialFinds = new AtomicInteger();
        fixture.application = fixture.application(new Payments() {
            @Override
            public Optional<SavedPayment> find(AccountId payerId, String idempotencyKey) {
                if (initialFinds.getAndIncrement() < 2) {
                    try {
                        simultaneousInitialReads.await(8, TimeUnit.SECONDS);
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure);
                    }
                    return Optional.empty();
                }
                return fixture.payments.values().stream()
                        .filter(payment -> payment.identity().quote().owner().equals(payerId))
                        .filter(payment -> payment.identity().idempotencyKey().equals(idempotencyKey))
                        .findFirst();
            }

            @Override
            public void save(SavedPayment payment) {
                fixture.payments.put(payment.identity().id(), payment);
                if (payment.view().state() == PaymentState.COMPLETED) {
                    firstPaymentFinished.countDown();
                }
            }
        });
        var accountLocks = new AtomicInteger();
        when(fixture.accounts.lockForAdmission(fixture.payer.accountId())).thenAnswer(call -> {
            if (accountLocks.incrementAndGet() > 1) {
                assertTrue(firstPaymentFinished.await(8, TimeUnit.SECONDS), "second admission waits for first commit");
            }
            return new AccountSnapshot(new AccountView(fixture.payer.accountId(), fixture.payer.role(),
                    VerificationLevel.BASIC, Optional.of(fixture.payerWallet)), AdmissionBlockStatus.CLEAR);
        });
        var executor = Executors.newFixedThreadPool(2);

        try {
            var firstRequest = executor.submit(fixture::pay);
            var secondRequest = executor.submit(fixture::pay);
            var first = firstRequest.get(12, TimeUnit.SECONDS);
            var second = secondRequest.get(12, TimeUnit.SECONDS);

            assertAll("D21 concurrent payer/key admission",
                    () -> assertEquals(first, second),
                    () -> assertEquals(PaymentState.COMPLETED, first.state()),
                    () -> assertEquals(ONE_PAYMENT, fixture.effects()),
                    () -> assertEquals(egp("647.50"), fixture.available()));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(8, TimeUnit.SECONDS));
        }
    }

    @Test
    void changedCorrelationIdDoesNotAffectReplayIdentity() {
        var fixture = new Fixture();
        var first = fixture.pay();
        var laterRequest = new Authenticated(fixture.payer.accountId(), fixture.payer.role(),
                new CorrelationId(UUID.randomUUID()));
        var replay = fixture.application.pay(fixture.command, laterRequest);

        assertAll(
                () -> assertEquals(first, replay),
                () -> assertEquals(ONE_PAYMENT, fixture.effects()));
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }

    private record Effects(long payments, long attempts, long evaluations, long holds, long submissions,
            long captures, long holdAudits, long captureAudits, long allAudits) {
    }

    private static final class Fixture {
        private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
        private final AccountPort accounts = mock(AccountPort.class);
        private final AccountBlockManagementService accountBlocks = mock(AccountBlockManagementService.class);
        private final FraudPort fraud = mock(FraudPort.class);
        private final WalletPort wallet = mock(WalletPort.class);
        private final BillerAdapter biller = mock(BillerAdapter.class);
        private final Clock clock = mock(Clock.class);
        private final Map<PaymentId, SavedPayment> payments = new ConcurrentHashMap<>();
        private final Map<QuoteId, AcceptedQuote> quotes = new HashMap<>();
        private final Map<WalletId, Money> balances = new HashMap<>();
        private final List<AuditFact> audits = new ArrayList<>();
        private final WalletId payerWallet = new WalletId(UUID.randomUUID());
        private final Authenticated payer;
        private final PayCommand command;
        private PaymentUseCases application;
        private int quoteReads;

        Fixture() {
            payer = addCustomer(payerWallet);
            command = quoteFor(payer);
            when(clock.instant()).thenReturn(NOW);
            when(fraud.recordAttempt(any())).thenAnswer(call -> {
                AttemptContext attempt = call.getArgument(0);
                return new AttemptSnapshot(UUID.randomUUID(), attempt.payerId(), attempt.attemptedAt());
            });
            when(fraud.evaluate(any())).thenReturn(new Approved());
            when(wallet.hold(any())).thenAnswer(call -> hold(call.getArgument(0)));
            when(wallet.capture(any())).thenAnswer(call -> new MovementRef(UUID.randomUUID()));
            when(biller.code()).thenReturn("ELECTROCO");
            when(biller.submit(any())).thenAnswer(call -> {
                BillerRequest request = call.getArgument(0);
                return new BillerResult(request.correlation(), ResultKind.CONFIRMED,
                        Optional.of(new ProviderEvidence("confirmation:" + request.correlation().value())), "PAID",
                        Optional.of("receipt:" + request.correlation().value()));
            });
            application = application(new RecordingPayments(payments));
        }

        private PaymentUseCases application(Payments paymentStore) {
            return new PaymentApplication(
                    id -> {
                        quoteReads++;
                        return Optional.ofNullable(quotes.get(id));
                    },
                    paymentStore,
                    accounts, accountBlocks, fraud, wallet, biller, fact -> {
                        audits.add(fact);
                        return new AuditId(fact.factId());
                    }, clock,
                    new LimitSnapshot(egp("5.00"), egp("10000.00"), egp("5000.00")), egp("0.00"));
        }

        private Authenticated addCustomer(WalletId walletId) {
            var actor = new Authenticated(new AccountId(UUID.randomUUID()),
                    AccountRole.CUSTOMER, new CorrelationId(UUID.randomUUID()));
            when(accounts.lockForAdmission(actor.accountId())).thenReturn(new AccountSnapshot(
                    new AccountView(actor.accountId(), actor.role(), VerificationLevel.BASIC, Optional.of(walletId)),
                    AdmissionBlockStatus.CLEAR));
            balances.put(walletId, egp("1000.00"));
            return actor;
        }

        private PayCommand quoteFor(Authenticated actor) {
            var id = new QuoteId(UUID.randomUUID());
            var offer = new OfferedQuote(id, new ServiceId(UUID.randomUUID()),
                    egp("350.00"), egp("2.50"), egp("352.50"), NOW.plusSeconds(300));
            quotes.put(id, new AcceptedQuote(actor.accountId(), offer, "ELECTROCO", "ELECTRICITY",
                    Map.of("meter", "123456"), new ProviderEvidence("inquiry-123")));
            return new PayCommand(id, "hc-01-key");
        }

        private WalletPort.HoldResult hold(HoldCommand command) {
            var total = command.principal().add(command.fee());
            var available = balances.get(command.walletId());
            if (available.amount().compareTo(total.amount()) < 0) {
                return new InsufficientFunds();
            }
            balances.put(command.walletId(), available.subtract(total));
            var movementId = UUID.randomUUID();
            return new Held(new HoldId(movementId), new MovementRef(movementId));
        }

        private PaymentView pay() {
            return application.pay(command, payer);
        }

        private Money available() {
            return balances.get(payerWallet);
        }

        private Effects effects() {
            return new Effects(payments.size(), callsTo(fraud, "recordAttempt"), callsTo(fraud, "evaluate"),
                    callsTo(wallet, "hold"), callsTo(biller, "submit"), callsTo(wallet, "capture"),
                    audits.stream().filter(fact -> fact.action().equals("HOLD")).count(),
                    audits.stream().filter(fact -> fact.action().equals("CAPTURE")).count(), audits.size());
        }

        private long callsTo(Object port, String method) {
            return mockingDetails(port).getInvocations().stream()
                    .filter(call -> call.getMethod().getName().equals(method))
                    .count();
        }
    }

    private record RecordingPayments(Map<PaymentId, SavedPayment> payments) implements Payments {
        @Override
        public Optional<SavedPayment> find(AccountId payerId, String idempotencyKey) {
            return payments.values().stream()
                    .filter(payment -> payment.identity().quote().owner().equals(payerId))
                    .filter(payment -> payment.identity().idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public void save(SavedPayment payment) {
            payments.put(payment.identity().id(), payment);
        }
    }
}
