package com.paylink.paylink.reconciliation.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentReconciliationPort.PaymentSnapshot;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.Finding;
import com.paylink.paylink.reconciliation.api.ReconciliationPort.FindingKind;
import com.paylink.paylink.settlement.api.SettlementPort.FileEvidence;
import com.paylink.paylink.settlement.api.SettlementPort.StoredSettlementRecord;

/** Exact-reference, exact-amount matching. No tolerance, rounding or outcome mutation is applied. */
public final class ReconciliationMatcher {
    public List<Finding> match(List<FileEvidence> files, List<PaymentSnapshot> payments) {
        Objects.requireNonNull(files);
        Objects.requireNonNull(payments);
        var byPaymentReference = new HashMap<String, PaymentSnapshot>();
        var byProviderCorrelation = new HashMap<String, PaymentSnapshot>();
        for (var payment : payments) {
            if (byPaymentReference.put(payment.reference().value(), payment) != null) {
                throw new IllegalArgumentException("Payment query returned a duplicate reference");
            }
            payment.providerCorrelation().map(ProviderCorrelation::value).ifPresent(correlation -> {
                if (byProviderCorrelation.put(correlation, payment) != null) {
                    throw new IllegalArgumentException("Payment query returned a duplicate provider correlation");
                }
            });
        }

        var records = files.stream()
                .flatMap(file -> file.records().stream())
                .sorted(Comparator.comparing((StoredSettlementRecord record) -> record.fileId().value().toString())
                        .thenComparingInt(StoredSettlementRecord::recordNumber))
                .toList();
        var findings = new ArrayList<Finding>();
        var representedPayments = new HashSet<String>();
        var firstByPayment = new HashMap<String, StoredSettlementRecord>();
        for (var record : records) {
            var byPublicReference = record.paymentReference()
                    .map(reference -> byPaymentReference.get(reference.value())).orElse(null);
            var byCorrelation = record.providerCorrelation()
                    .map(correlation -> byProviderCorrelation.get(correlation.value())).orElse(null);
            if (byPublicReference != null && byCorrelation != null
                    && !byPublicReference.reference().equals(byCorrelation.reference())) {
                representedPayments.add(byPublicReference.reference().value());
                representedPayments.add(byCorrelation.reference().value());
                findings.add(finding(FindingKind.CONFLICTING_EVIDENCE, record, null));
                continue;
            }
            var payment = byPublicReference != null ? byPublicReference : byCorrelation;
            if (payment == null) {
                findings.add(finding(FindingKind.UNMATCHED_SETTLEMENT, record, null));
                continue;
            }

            var paymentReference = payment.reference().value();
            representedPayments.add(paymentReference);
            var prior = firstByPayment.putIfAbsent(paymentReference, record);
            if (prior != null) {
                var kind = sameEvidence(prior, record)
                        ? FindingKind.DUPLICATE_SETTLEMENT : FindingKind.CONFLICTING_EVIDENCE;
                findings.add(finding(kind, record, payment));
                continue;
            }

            if ((record.paymentReference().isPresent() && byPublicReference == null)
                    || (record.providerCorrelation().isPresent()
                    && (payment.providerCorrelation().isEmpty()
                    || !record.providerCorrelation().equals(payment.providerCorrelation())))) {
                findings.add(finding(FindingKind.PROVIDER_REFERENCE_MISMATCH, record, payment));
            } else if (payment.state() == com.paylink.paylink.payments.api.PaymentUseCases.PaymentState.FAILED) {
                findings.add(finding(FindingKind.CONFLICTING_EVIDENCE, record, payment));
            } else if (!record.currency().equals(payment.currency())) {
                findings.add(finding(FindingKind.CURRENCY_MISMATCH, record, payment));
            } else if (record.amount().compareTo(payment.providerAmount()) != 0) {
                findings.add(finding(FindingKind.AMOUNT_MISMATCH, record, payment));
            } else {
                findings.add(finding(FindingKind.EXACT_MATCH, record, payment));
            }
        }

        payments.stream().sorted(Comparator.comparing(payment -> payment.reference().value()))
                .filter(payment -> !representedPayments.contains(payment.reference().value()))
                .map(payment -> finding(FindingKind.MISSING_SETTLEMENT, null, payment))
                .forEach(findings::add);
        return List.copyOf(findings);
    }

    private static boolean sameEvidence(StoredSettlementRecord first, StoredSettlementRecord second) {
        return first.paymentReference().equals(second.paymentReference())
                && first.providerCorrelation().equals(second.providerCorrelation())
                && first.providerTransactionReference().equals(second.providerTransactionReference())
                && first.amount().compareTo(second.amount()) == 0
                && first.currency().equals(second.currency());
    }

    private static Finding finding(FindingKind kind, StoredSettlementRecord record, PaymentSnapshot payment) {
        var identity = record == null ? "payment:" + payment.reference().value()
                : "record:" + record.recordId();
        var key = kind.name() + ":" + identity;
        return new Finding(kind, key,
                record == null ? null : record.fileId(),
                record == null ? null : record.recordId(),
                payment == null ? record.paymentReference().map(reference -> reference.value()).orElse(null)
                        : payment.reference().value(),
                payment == null ? record.providerCorrelation().map(ProviderCorrelation::value).orElse(null)
                        : payment.providerCorrelation().map(ProviderCorrelation::value).orElse(null),
                record == null ? null : amountText(record.amount()),
                record == null ? null : record.currency().getCurrencyCode(),
                payment == null ? null : amountText(payment.providerAmount()),
                payment == null ? null : payment.currency().getCurrencyCode());
    }

    private static String amountText(java.math.BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }
}
