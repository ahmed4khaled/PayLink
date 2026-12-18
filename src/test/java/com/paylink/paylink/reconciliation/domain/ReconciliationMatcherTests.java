package com.paylink.paylink.reconciliation.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentReconciliationPort.PaymentSnapshot;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.FindingKind;
import com.paylink.paylink.settlement.api.SettlementPort.FileEvidence;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import com.paylink.paylink.settlement.api.SettlementPort.StoredSettlementRecord;
import org.junit.jupiter.api.Test;

class ReconciliationMatcherTests {
    private static final Instant ADMITTED = Instant.parse("2026-12-17T12:00:00Z");
    private static final Currency EGP = Currency.getInstance("EGP");
    private final ReconciliationMatcher matcher = new ReconciliationMatcher();

    @Test
    void exactMatchUsesPaymentReferenceProviderCorrelationAndExactAmount() {
        var results = matcher.match(List.of(file(record(1, "payment-1", "correlation-1", "12.50", EGP))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));

        assertEquals(List.of(FindingKind.EXACT_MATCH), results.stream().map(result -> result.kind()).toList());
    }

    @Test
    void settlementForFailedPaymentIsReportedAsAStateConflict() {
        var failedPayment = payment("payment-1", "correlation-1", "12.50", EGP, PaymentState.FAILED);
        var results = matcher.match(List.of(file(record(1, "payment-1", "correlation-1", "12.50", EGP))),
                List.of(failedPayment));

        assertEquals(List.of(FindingKind.CONFLICTING_EVIDENCE),
                results.stream().map(result -> result.kind()).toList());
    }

    @Test
    void emitsUnmatchedAndMissingFindingsWithoutClaimingProviderAbsence() {
        var results = matcher.match(List.of(file(record(1, null, "unknown-correlation", "12.50", EGP))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));

        assertEquals(List.of(FindingKind.UNMATCHED_SETTLEMENT, FindingKind.MISSING_SETTLEMENT),
                results.stream().map(result -> result.kind()).toList());
    }

    @Test
    void classifiesAmountCurrencyAndReferenceDifferencesExactly() {
        var amount = matcher.match(List.of(file(record(1, "payment-1", "correlation-1", "11.00", EGP))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));
        var currency = matcher.match(List.of(file(record(1, "payment-1", "correlation-1", "12.50",
                        Currency.getInstance("USD")))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));
        var reference = matcher.match(List.of(file(record(1, "payment-1", "wrong-correlation", "12.50", EGP))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));

        assertEquals(FindingKind.AMOUNT_MISMATCH, amount.getFirst().kind());
        assertEquals(FindingKind.CURRENCY_MISMATCH, currency.getFirst().kind());
        assertEquals(FindingKind.PROVIDER_REFERENCE_MISMATCH, reference.getFirst().kind());
    }

    @Test
    void duplicateAndConflictingSettlementRowsRemainDistinctFindings() {
        var duplicate = record(1, "payment-1", "correlation-1", "12.50", EGP);
        var same = record(2, "payment-1", "correlation-1", "12.500", EGP);
        var conflict = record(3, "payment-1", "correlation-1", "13.00", EGP);
        var results = matcher.match(List.of(file(duplicate, same, conflict)),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP)));

        assertEquals(List.of(FindingKind.EXACT_MATCH, FindingKind.DUPLICATE_SETTLEMENT,
                FindingKind.CONFLICTING_EVIDENCE), results.stream().map(result -> result.kind()).toList());
    }

    @Test
    void contradictoryPaymentAndProviderReferencesAreConflictingEvidence() {
        var results = matcher.match(List.of(file(record(1, "payment-1", "correlation-2", "12.50", EGP))),
                List.of(payment("payment-1", "correlation-1", "12.50", EGP),
                        payment("payment-2", "correlation-2", "12.50", EGP)));

        assertEquals(List.of(FindingKind.CONFLICTING_EVIDENCE),
                results.stream().map(result -> result.kind()).toList());
    }

    @Test
    void rejectsDuplicatePaymentReferencesOrProviderCorrelationsFromPaymentPort() {
        var first = payment("payment-1", "correlation-1", "12.50", EGP);
        var duplicateReference = payment("payment-1", "correlation-2", "12.50", EGP);
        var duplicateCorrelation = payment("payment-2", "correlation-1", "12.50", EGP);

        assertThrows(IllegalArgumentException.class,
                () -> matcher.match(List.of(), List.of(first, duplicateReference)));
        assertThrows(IllegalArgumentException.class,
                () -> matcher.match(List.of(), List.of(first, duplicateCorrelation)));
    }

    private static FileEvidence file(StoredSettlementRecord... records) {
        var fileId = new SettlementFileId(new UUID(0, 1));
        var stored = java.util.Arrays.stream(records).map(record -> new StoredSettlementRecord(
                record.recordId(), record.recordNumber(), record.paymentReference(), record.providerCorrelation(),
                record.providerTransactionReference(), record.amount(), record.currency(), fileId)).toList();
        return new FileEvidence(fileId, "ElectroCo", "bank-feed", "file-1", "a".repeat(64),
                "b".repeat(64), stored);
    }

    private static StoredSettlementRecord record(int number, String payment, String correlation,
            String amount, Currency currency) {
        return new StoredSettlementRecord(new UUID(0, number + 10), number,
                Optional.ofNullable(payment).map(PaymentReference::new),
                Optional.ofNullable(correlation).map(ProviderCorrelation::new), Optional.empty(),
                new BigDecimal(amount), currency, new SettlementFileId(new UUID(0, 1)));
    }

    private static PaymentSnapshot payment(String reference, String correlation, String amount, Currency currency) {
        return payment(reference, correlation, amount, currency, PaymentState.SENT_TO_BILLER);
    }

    private static PaymentSnapshot payment(String reference, String correlation, String amount, Currency currency,
            PaymentState state) {
        return new PaymentSnapshot(new PaymentReference(reference), "ElectroCo",
                Optional.of(new ProviderCorrelation(correlation)), state,
                new BigDecimal(amount), currency, ADMITTED);
    }
}
