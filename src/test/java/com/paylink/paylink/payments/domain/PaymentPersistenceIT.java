package com.paylink.paylink.payments.domain;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.paylink.paylink.shared.Money;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(DailyExposureService.class)
class PaymentPersistenceIT {
    private static final Instant CREATED = Instant.parse("2026-12-07T22:02:03.123456Z");
    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 8);
    private static final Map<String, String> SUBSCRIBER = Map.of("meter", "0004321", "region", "007-NE");
    private static final AtomicInteger PHONE_SUFFIX = new AtomicInteger(3000);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired
    private PaymentQuoteRepository quotes;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private DailyExposureService exposure;

    @Autowired
    private PaymentStatusHistoryRepository history;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entities;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private Environment environment;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void caller() {
        transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void hibernateValidatesTheProductionFlywaySchema() {
        assertEquals("validate", environment.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
        assertTrue(entityManagerFactory.unwrap(SessionFactory.class).isOpen());
        for (var type : List.of(PaymentQuoteEntity.class, PaymentEntity.class, PaymentStatusHistoryEntity.class)) {
            assertEquals(type, entityManagerFactory.getMetamodel().entity(type).getJavaType());
        }
        var versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"), versions);
    }

    @Test
    void dailyExposureReturnsZeroEgpForAnEmptyPayer() {
        assertEquals(egp("0.00"), exposure.dailyExposure(payer().accountId(), BUSINESS_DATE));
    }

    @ParameterizedTest
    @CsvSource({
        "INITIATED, 0.00", "FUNDS_HELD, 352.50", "SENT_TO_BILLER, 352.50", "UNKNOWN, 352.50",
        "COMPLETED, 352.50", "FAILED, 352.50", "REJECTED, 0.00", "REFUNDED, 0.00"
    })
    void dailyExposureUsesStatusUnderTheHoldAndReleaseInvariant(PaymentStatus status, String expected) {
        var owner = payer();
        storeExposurePayment(owner, storedQuote(owner, catalog()), CREATED, status);

        assertEquals(egp(expected), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void dailyExposureAddsEachAcceptedPrincipalAndFeeExactly() {
        var owner = payer();
        var route = catalog();
        var first = quote(UUID.randomUUID(), owner, route, SUBSCRIBER, egp("5.01"), egp("0.09"));
        var second = quote(UUID.randomUUID(), owner, route, SUBSCRIBER, egp("6.02"), egp("0.18"));
        storeQuote(first);
        storeQuote(second);
        storeExposurePayment(owner, first, CREATED, PaymentStatus.FUNDS_HELD);
        storeExposurePayment(owner, second, CREATED, PaymentStatus.COMPLETED);

        assertEquals(egp("11.30"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void dailyExposureCountsPaymentsSharingOneQuoteSeparately() {
        var owner = payer();
        var accepted = storedQuote(owner, catalog());
        storeExposurePayment(owner, accepted, CREATED, PaymentStatus.COMPLETED);
        storeExposurePayment(owner, accepted, CREATED, PaymentStatus.FAILED);

        assertEquals(egp("705.00"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void dailyExposureSeparatesPayers() {
        var owner = payer();
        var other = payer();
        var route = catalog();
        storeExposurePayment(owner, storedQuote(owner, route), CREATED, PaymentStatus.UNKNOWN);
        storeExposurePayment(other, storedQuote(other, route), CREATED, PaymentStatus.COMPLETED);

        assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void dailyExposureIncludesTheExactCairoStartAndExcludesAdjacentDays() {
        var owner = payer();
        var route = catalog();
        var start = Instant.parse("2026-12-07T22:00:00Z");
        var nextStart = Instant.parse("2026-12-08T22:00:00Z");
        storeHeldExposureAt(owner, route, start);
        assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));

        storeHeldExposureAt(owner, route, start.minusNanos(1_000));
        storeHeldExposureAt(owner, route, nextStart);
        storeHeldExposureAt(owner, route, nextStart.plusSeconds(3_600));
        assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void dailyExposureUsesCairoAdmissionDateEvenWhenUtcAndPricingDatesDiffer() {
        var owner = payer();
        var admitted = Instant.parse("2026-12-07T22:00:30Z");
        var accepted = storeHeldExposureAt(owner, catalog(), admitted);
        var utcDate = LocalDate.ofInstant(admitted, ZoneOffset.UTC);
        assertEquals(utcDate, accepted.pricingBusinessDate());
        assertNotEquals(BUSINESS_DATE, utcDate);

        assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
        assertEquals(egp("0.00"), exposure.dailyExposure(owner.accountId(), utcDate));
    }

    @Test
    void dailyExposureUsesTheNextLocalStartOnCairosShortDay() {
        var owner = payer();
        var route = catalog();
        // Cairo skips midnight on 24 April 2026. This local day spans 23 hours.
        var shortDay = LocalDate.of(2026, 4, 24);
        var start = Instant.parse("2026-04-23T22:00:00Z");
        var nextStart = Instant.parse("2026-04-24T21:00:00Z");
        storeHeldExposureAt(owner, route, start);
        storeHeldExposureAt(owner, route, nextStart.minusNanos(1_000));
        assertEquals(egp("705.00"), exposure.dailyExposure(owner.accountId(), shortDay));

        storeHeldExposureAt(owner, route, start.minusNanos(1_000));
        storeHeldExposureAt(owner, route, nextStart);
        assertEquals(egp("705.00"), exposure.dailyExposure(owner.accountId(), shortDay));
    }

    @Test
    void dailyExposureKeepsTheOriginalAdmissionDateAfterLaterCompletion() {
        var owner = payer();
        var accepted = storedQuote(owner, catalog());
        var payment = storeExposurePayment(owner, accepted, CREATED, PaymentStatus.SENT_TO_BILLER);
        var completed = Instant.parse("2026-12-09T10:00:00Z");
        transactions.executeWithoutResult(status -> {
            payments.findById(payment.id()).orElseThrow().transitionTo(PaymentStatus.COMPLETED, "PAID", "receipt");
            history.insert(initial(payment.id()));
            history.insert(new PaymentStatusHistoryEntity(payment.id(), 2, PaymentStatus.INITIATED,
                    PaymentStatus.FUNDS_HELD, "HELD", null, CREATED));
            history.insert(new PaymentStatusHistoryEntity(payment.id(), 3, PaymentStatus.FUNDS_HELD,
                    PaymentStatus.SENT_TO_BILLER, "DISPATCHED", null, CREATED));
            history.insert(new PaymentStatusHistoryEntity(payment.id(), 4, PaymentStatus.SENT_TO_BILLER,
                    PaymentStatus.COMPLETED, "PAID", null, completed));
        });

        assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
        assertEquals(egp("0.00"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE.plusDays(1)));
    }

    @Test
    void dailyExposureSeesCallerWritesAndExcludesTheUnheldCurrentPayment() {
        var owner = payer();
        var accepted = storedQuote(owner, catalog());
        transactions.executeWithoutResult(status -> {
            var earlier = exposurePayment(owner, accepted, CREATED);
            payments.insert(earlier);
            earlier.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
            payments.insert(exposurePayment(owner, accepted, CREATED.plusSeconds(1)));

            assertEquals(egp("352.50"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
            status.setRollbackOnly();
        });
        assertEquals(egp("0.00"), exposure.dailyExposure(owner.accountId(), BUSINESS_DATE));
    }

    @Test
    void quoteReloadsWithItsOriginalRoutingEvidenceAndOwner() {
        var owner = payer();
        var catalog = catalog();
        var quote = quote(owner, catalog);
        transactions.executeWithoutResult(status -> {
            quotes.insert(quote);
            flushAndClear();

            var found = quotes.findByIdAndPayerAccountId(quote.id(), owner.accountId()).orElseThrow();
            assertEquals(quote.id(), found.id());
            assertEquals(owner.accountId(), found.payerAccountId());
            assertEquals(catalog.billerId(), found.billerId());
            assertEquals(catalog.serviceId(), found.serviceId());
            assertEquals(catalog.billerCode(), found.billerCode());
            assertEquals("ELECTRICITY", found.providerServiceCode());
            assertEquals(BUSINESS_DATE, found.pricingBusinessDate());
            assertEquals("pricing-accepted", found.pricingEvidenceRef());
            assertEquals("inquiry-accepted", found.inquiryEvidenceRef());
            assertEquals(CREATED, found.createdAt());
            assertEquals(CREATED.plusSeconds(300), found.expiresAt());
            assertTrue(quotes.findByIdAndPayerAccountId(quote.id(), UUID.randomUUID()).isEmpty());
        });
    }

    @Test
    void subscriberValuesRoundTripAsJsonStringsWithLeadingZeros() {
        var owner = payer();
        var catalog = catalog();
        var fields = new HashMap<>(SUBSCRIBER);
        var quote = quote(UUID.randomUUID(), owner, catalog, fields, egp("350.00"), egp("2.50"));
        fields.put("meter", "changed-after-construction");
        storeQuote(quote);

        var found = quotes.findByIdAndPayerAccountId(quote.id(), owner.accountId()).orElseThrow();
        assertEquals(SUBSCRIBER, found.subscriberFields());
        assertThrows(UnsupportedOperationException.class, () -> found.subscriberFields().put("meter", "mutated"));
        assertEquals("string", jdbc.queryForObject(
                "SELECT jsonb_typeof(subscriber_fields->'meter') FROM payment_quotes WHERE quote_id = ?",
                String.class, quote.id()));
        assertEquals("0004321", jdbc.queryForObject(
                "SELECT subscriber_fields->>'meter' FROM payment_quotes WHERE quote_id = ?", String.class, quote.id()));
    }

    @Test
    void monetarySnapshotKeepsEgpAndNumericPrecisionWithoutRounding() {
        var owner = payer();
        var catalog = catalog();
        var principal = egp("9999999999999900.01");
        var fee = egp("0.09");
        var quote = quote(UUID.randomUUID(), owner, catalog, SUBSCRIBER, principal, fee);
        storeQuote(quote);

        var payment = payment(owner, quote, "precision");
        storePayment(payment);
        var reloaded = payments.findById(payment.id()).orElseThrow();
        var amount = quotes.findByIdAndPayerAccountId(reloaded.quoteId(), reloaded.payerAccountId()).orElseThrow();
        assertEquals(principal, amount.principal());
        assertEquals(fee, amount.fee());
        assertEquals(egp("9999999999999900.10"), amount.total());

        assertThrows(IllegalArgumentException.class,
                () -> quote(UUID.randomUUID(), owner, catalog, SUBSCRIBER, egp("350.001"), fee));
        var usd = new Money(new BigDecimal("350.00"), Currency.getInstance("USD"));
        var usdFee = new Money(BigDecimal.ZERO, usd.currency());
        assertThrows(IllegalArgumentException.class,
                () -> quote(UUID.randomUUID(), owner, catalog, SUBSCRIBER, usd, usdFee));
    }

    @Test
    void assignedQuoteIdInsertsAndCannotReplaceTheOriginalSnapshot() {
        var owner = payer();
        var catalog = catalog();
        var quote = quote(owner, catalog);
        storeQuote(quote);
        var changed = quote(quote.id(), owner, catalog, SUBSCRIBER, egp("100.00"), egp("1.00"));

        rejects("23505", () -> storeQuote(changed));
        var original = quotes.findByIdAndPayerAccountId(quote.id(), owner.accountId()).orElseThrow();
        assertEquals(quote.total(), original.total());
    }

    @Test
    void paymentReloadsAndSupportsAllThreeLookupKeys() {
        var owner = payer();
        var quote = storedQuote(owner, catalog());
        var payment = payment(owner, quote, "case-Key");
        storePayment(payment);

        var found = payments.findById(payment.id()).orElseThrow();
        assertEquals(payment.id(), found.id());
        assertEquals(payment.publicReference(), found.publicReference());
        assertEquals(owner.accountId(), found.payerAccountId());
        assertEquals(owner.walletId(), found.payerWalletId());
        assertEquals(quote.id(), found.quoteId());
        assertEquals(quote.billerId(), found.billerId());
        assertEquals("case-Key", found.idempotencyKey());
        assertEquals(CREATED, found.createdAt());
        assertEquals(PaymentStatus.INITIATED, found.status());
        assertNull(found.fingerprintVersion());
        assertNull(found.requestFingerprint());
        assertNull(found.providerCorrelation());
        assertNull(found.dispatchClaimedAt());
        assertNull(found.resultCode());
        assertNull(found.receiptReference());

        assertEquals(payment.id(), payments.findByPublicReference(payment.publicReference()).orElseThrow().id());
        assertEquals(payment.id(), payments.findByPayerAccountIdAndIdempotencyKey(owner.accountId(), "case-Key")
                .orElseThrow().id());
        assertTrue(payments.findByPayerAccountIdAndIdempotencyKey(owner.accountId(), "case-key").isEmpty());
        assertTrue(payments.findByPayerAccountIdAndIdempotencyKey(UUID.randomUUID(), "case-Key").isEmpty());
    }

    @Test
    void dirtyCheckingPersistsDispatchResultAndOpaqueFingerprintThroughValidStatusEdges() {
        var payment = storedPayment();
        var fingerprint = new byte[] {0, 37, -1};
        var claimedAt = CREATED.plusSeconds(3);
        transactions.executeWithoutResult(status -> {
            var current = payments.findForUpdate(payment.id()).orElseThrow();
            assertThrows(InvalidPaymentTransitionException.class,
                    () -> current.transitionTo(PaymentStatus.COMPLETED, "PAID", "receipt-1"));
            current.recordFingerprint((short) 2, fingerprint);
            fingerprint[1] = 0;
            current.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
            current.recordDispatch("provider-payment-1", claimedAt);
            current.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
            current.transitionTo(PaymentStatus.COMPLETED, "PAID", "receipt-1");
            flushAndClear();

            var reloaded = payments.findById(payment.id()).orElseThrow();
            assertEquals(PaymentStatus.COMPLETED, reloaded.status());
            assertEquals(Short.valueOf((short) 2), reloaded.fingerprintVersion());
            assertArrayEquals(new byte[] {0, 37, -1}, reloaded.requestFingerprint());
            reloaded.requestFingerprint()[1] = 0;
            assertArrayEquals(new byte[] {0, 37, -1}, reloaded.requestFingerprint());
            assertEquals("provider-payment-1", reloaded.providerCorrelation());
            assertEquals(claimedAt, reloaded.dispatchClaimedAt());
            assertEquals("PAID", reloaded.resultCode());
            assertEquals("receipt-1", reloaded.receiptReference());
            assertEquals(payment.publicReference(), reloaded.publicReference());
        });
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM payments WHERE payment_id = ?",
                String.class, payment.id()));
    }

    @Test
    void differentPayersCanReuseTheSameKeyButTheSamePayerCannot() {
        var first = payer();
        var second = payer();
        var catalog = catalog();
        var firstQuote = storedQuote(first, catalog);
        var original = payment(first, firstQuote, "shared-key");
        var independent = payment(second, storedQuote(second, catalog), "shared-key");
        storePayment(original);
        storePayment(independent);

        var duplicate = payment(first, storedQuote(first, catalog), "shared-key");
        rejects("23505", () -> storePayment(duplicate));
        assertEquals(original.id(), payments.findByPayerAccountIdAndIdempotencyKey(first.accountId(), "shared-key")
                .orElseThrow().id());
        assertEquals(independent.id(), payments.findByPayerAccountIdAndIdempotencyKey(second.accountId(), "shared-key")
                .orElseThrow().id());
        assertTrue(payments.findById(duplicate.id()).isEmpty());
    }

    @Test
    void ownershipAndCompositeForeignKeysRejectMismatchedQuoteWalletAndBiller() {
        var owner = payer();
        var other = payer();
        var catalog = catalog();
        var quote = storedQuote(owner, catalog);

        rejects("23503", () -> storePayment(payment(other, quote, "wrong-quote-owner")));
        var wrongWallet = new Payer(owner.accountId(), other.walletId());
        rejects("23503", () -> storePayment(payment(wrongWallet, quote, "wrong-wallet-owner")));
        var otherCatalog = catalog();
        var wrongBiller = new PaymentEntity(UUID.randomUUID(), "wrong-biller-ref", owner.accountId(), owner.walletId(),
                quote.id(), otherCatalog.billerId(), "wrong-biller-key", CREATED);
        rejects("23503", () -> storePayment(wrongBiller));
        var unknownQuote = quote(owner, catalog);
        rejects("23503", () -> storePayment(payment(owner, unknownQuote, "missing-quote")));
    }

    @Test
    void reloadsHistoryByCompositeIdentityInSequenceOrder() {
        var payment = storedPayment();
        var unrelated = storedPayment();
        transactions.executeWithoutResult(status -> {
            history.insert(initial(unrelated.id()));
            history.insert(new PaymentStatusHistoryEntity(payment.id(), 3, PaymentStatus.FUNDS_HELD,
                    PaymentStatus.SENT_TO_BILLER, "DISPATCHED", "dispatch-1", CREATED.plusSeconds(2)));
            history.insert(initial(payment.id()));
            history.insert(new PaymentStatusHistoryEntity(payment.id(), 2, PaymentStatus.INITIATED,
                    PaymentStatus.FUNDS_HELD, "HELD", "hold-1", CREATED.plusSeconds(1)));
            var current = payments.findById(payment.id()).orElseThrow();
            current.transitionTo(PaymentStatus.FUNDS_HELD, null, null);
            current.transitionTo(PaymentStatus.SENT_TO_BILLER, null, null);
            flushAndClear();

            var ordered = history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id());
            assertEquals(List.of(new PaymentStatusHistoryEntity.Id(payment.id(), 1),
                    new PaymentStatusHistoryEntity.Id(payment.id(), 2),
                    new PaymentStatusHistoryEntity.Id(payment.id(), 3)),
                    ordered.stream().map(PaymentStatusHistoryEntity::id).toList());
            assertEquals(List.of(PaymentStatus.INITIATED, PaymentStatus.FUNDS_HELD, PaymentStatus.SENT_TO_BILLER),
                    ordered.stream().map(PaymentStatusHistoryEntity::toStatus).toList());
            assertNull(ordered.getFirst().fromStatus());
            assertNull(ordered.getFirst().evidenceRef());
            var last = ordered.getLast();
            assertEquals(PaymentStatus.FUNDS_HELD, last.fromStatus());
            assertEquals("DISPATCHED", last.reasonCode());
            assertEquals("dispatch-1", last.evidenceRef());
            assertEquals(CREATED.plusSeconds(2), last.occurredAt());
        });
    }

    @Test
    void historyCannotBeReplacedByInsertOrOverwrittenWithSql() {
        var payment = storedPayment();
        transactions.executeWithoutResult(status -> history.insert(initial(payment.id())));
        var duplicate = new PaymentStatusHistoryEntity(payment.id(), 1, null, PaymentStatus.INITIATED, "REPLACE",
                null, CREATED.plusSeconds(1));

        rejects("23505", () -> transactions.executeWithoutResult(status -> {
            history.insert(duplicate);
            entities.flush();
        }));
        rejects("55000", () -> jdbc.update("""
                UPDATE payment_status_history SET reason_code = 'OVERWRITE' WHERE payment_id = ? AND sequence_no = 1
                """, payment.id()));
        var kept = history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id());
        assertEquals(1, kept.size());
        assertEquals("ADMITTED", kept.getFirst().reasonCode());
        assertEquals(CREATED, kept.getFirst().occurredAt());
    }

    @Test
    void callerRollbackRemovesFlushedQuotePaymentAndHistory() {
        var owner = payer();
        var quote = quote(owner, catalog());
        var payment = payment(owner, quote, "rollback-key");

        transactions.executeWithoutResult(status -> {
            quotes.insert(quote);
            payments.insert(payment);
            history.insert(initial(payment.id()));
            flushAndClear();
            assertTrue(quotes.findByIdAndPayerAccountId(quote.id(), owner.accountId()).isPresent());
            assertTrue(payments.findById(payment.id()).isPresent());
            assertEquals(1, history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id()).size());
            status.setRollbackOnly();
        });

        assertFalse(quotes.findByIdAndPayerAccountId(quote.id(), owner.accountId()).isPresent());
        assertFalse(payments.findById(payment.id()).isPresent());
        assertTrue(history.findByIdPaymentIdOrderByIdSequenceNoAsc(payment.id()).isEmpty());
    }

    @Test
    void insertsAndLockAcquisitionRequireAnExistingCallerTransaction() {
        var quote = quote(payer(), catalog());
        var payment = storedPayment();

        assertThrows(IllegalTransactionStateException.class, () -> quotes.insert(quote));
        assertThrows(IllegalTransactionStateException.class, () -> payments.findForUpdate(payment.id()));
    }

    @Test
    @Timeout(20)
    void pessimisticWriteBlocksASecondPostgresTransactionUntilCommit() throws InterruptedException {
        var payment = storedPayment();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = transactions.execute(status -> {
                int holderBackend = backend();
                assertEquals(payment.id(), payments.findForUpdate(payment.id()).orElseThrow().id());
                var contenderBackend = new CompletableFuture<Integer>();
                var result = executor.submit(() -> transactions.execute(other -> {
                    jdbc.execute("SET LOCAL lock_timeout = '8s'");
                    jdbc.execute("SET LOCAL statement_timeout = '10s'");
                    contenderBackend.complete(backend());
                    return payments.findForUpdate(payment.id()).orElseThrow().id();
                }));
                int blocked = assertDoesNotThrow(() -> contenderBackend.get(4, SECONDS));
                assertNotEquals(holderBackend, blocked);
                awaitBlocking(blocked, holderBackend);
                assertFalse(result.isDone());
                return result;
            });
            assertEquals(payment.id(), assertDoesNotThrow(() -> pending.get(8, SECONDS)));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, SECONDS));
        }
    }

    private void awaitBlocking(int blocked, int blocker) {
        long deadline = System.nanoTime() + SECONDS.toNanos(4);
        do {
            var waiting = jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, blocker, blocked);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            assertDoesNotThrow(() -> Thread.sleep(20));
        } while (System.nanoTime() < deadline);
        fail("Contender did not wait on the transaction holding the payment row");
    }

    private int backend() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private void flushAndClear() {
        entities.flush();
        entities.clear();
    }

    private Payer payer() {
        var account = UUID.randomUUID();
        var wallet = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accounts (account_id, normalized_phone, full_name, role) VALUES (?, ?, ?, 'CUSTOMER')
                """, account, "+201002" + PHONE_SUFFIX.incrementAndGet(), "Payment Persistence Fixture");
        jdbc.update("INSERT INTO wallets (wallet_id, account_id) VALUES (?, ?)", wallet, account);
        return new Payer(account, wallet);
    }

    private Catalog catalog() {
        var biller = UUID.randomUUID();
        var service = UUID.randomUUID();
        var code = "electroco-" + biller;
        jdbc.update("INSERT INTO billers (biller_id, code, display_name) VALUES (?, ?, 'ElectroCo')", biller, code);
        jdbc.update("""
                INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name)
                VALUES (?, ?, 'ELECTRICITY', 'Electricity')
                """, service, biller);
        return new Catalog(biller, service, code);
    }

    private static PaymentQuoteEntity quote(Payer payer, Catalog catalog) {
        return quote(UUID.randomUUID(), payer, catalog, SUBSCRIBER, egp("350.00"), egp("2.50"));
    }

    private static PaymentQuoteEntity quote(UUID id, Payer owner, Catalog catalog, Map<String, String> fields,
            Money principal, Money fee) {
        return new PaymentQuoteEntity(id, owner.accountId(), catalog.serviceId(), catalog.billerId(),
                catalog.billerCode(), "ELECTRICITY", fields, principal, fee, principal.add(fee), BUSINESS_DATE,
                "pricing-accepted", "inquiry-accepted", CREATED, CREATED.plusSeconds(300));
    }

    private PaymentQuoteEntity storedQuote(Payer payer, Catalog catalog) {
        var quote = quote(payer, catalog);
        storeQuote(quote);
        return quote;
    }

    private void storeQuote(PaymentQuoteEntity quote) {
        transactions.executeWithoutResult(status -> {
            quotes.insert(quote);
            flushAndClear();
        });
    }

    private static PaymentEntity payment(Payer payer, PaymentQuoteEntity quote, String key) {
        var id = UUID.randomUUID();
        return new PaymentEntity(id, "PAY-" + id, payer.accountId(), payer.walletId(), quote.id(),
                quote.billerId(), key, CREATED);
    }

    private PaymentEntity storedPayment() {
        var owner = payer();
        var payment = payment(owner, storedQuote(owner, catalog()), "payment-key");
        storePayment(payment);
        return payment;
    }

    private void storePayment(PaymentEntity payment) {
        transactions.executeWithoutResult(status -> {
            payments.insert(payment);
            flushAndClear();
        });
    }

    private PaymentQuoteEntity storeHeldExposureAt(Payer owner, Catalog route, Instant admittedAt) {
        var quotedAt = admittedAt.minusSeconds(60);
        var pricingDate = LocalDate.ofInstant(quotedAt, ZoneId.of("Africa/Cairo"));
        var principal = egp("350.00");
        var fee = egp("2.50");
        var accepted = new PaymentQuoteEntity(UUID.randomUUID(), owner.accountId(), route.serviceId(),
                route.billerId(), route.billerCode(), "ELECTRICITY", SUBSCRIBER, principal, fee, principal.add(fee),
                pricingDate, "pricing-accepted", "inquiry-accepted", quotedAt, quotedAt.plusSeconds(300));
        storeQuote(accepted);
        storeExposurePayment(owner, accepted, admittedAt, PaymentStatus.FUNDS_HELD);
        return accepted;
    }

    private PaymentEntity storeExposurePayment(Payer owner, PaymentQuoteEntity accepted, Instant admittedAt,
            PaymentStatus status) {
        var payment = exposurePayment(owner, accepted, admittedAt);
        transactions.executeWithoutResult(transaction -> {
            payments.insert(payment);
            entities.flush();
            // Set the Payment snapshot for the query. Wallet postings are outside these fixtures.
            jdbc.update("UPDATE payments SET status = ? WHERE payment_id = ?", status.name(), payment.id());
        });
        return payment;
    }

    private static PaymentEntity exposurePayment(Payer owner, PaymentQuoteEntity accepted, Instant admittedAt) {
        var id = UUID.randomUUID();
        return new PaymentEntity(id, "PAY-" + id, owner.accountId(), owner.walletId(), accepted.id(),
                accepted.billerId(), "exposure-" + id, admittedAt);
    }

    private static PaymentStatusHistoryEntity initial(UUID paymentId) {
        return new PaymentStatusHistoryEntity(paymentId, 1, null, PaymentStatus.INITIATED, "ADMITTED", null, CREATED);
    }

    private static Money egp(String amount) {
        return new Money(new BigDecimal(amount), Currency.getInstance("EGP"));
    }

    private static void rejects(String state, Runnable write) {
        var failure = assertThrows(RuntimeException.class, write::run);
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException databaseError) {
                assertEquals(state, databaseError.getSQLState());
                return;
            }
        }
        fail("Expected PostgreSQL SQLSTATE " + state, failure);
    }

    private record Payer(UUID accountId, UUID walletId) {
    }

    private record Catalog(UUID billerId, UUID serviceId, String billerCode) {
    }
}
