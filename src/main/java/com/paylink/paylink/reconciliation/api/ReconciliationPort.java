package com.paylink.paylink.reconciliation.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import com.paylink.paylink.settlement.api.SettlementPort.SettlementFileId;
import com.paylink.paylink.shared.ContractValues;

/** Deterministic, append-only reconciliation boundary. It never mutates Payment or Wallet. */
public interface ReconciliationPort {
    ReconciliationResult reconcile(ReconciliationCommand command, ActorContext actor);

    enum RunDisposition { CREATED, DUPLICATE, CONFLICT }

    enum FindingKind {
        EXACT_MATCH,
        UNMATCHED_SETTLEMENT,
        MISSING_SETTLEMENT,
        AMOUNT_MISMATCH,
        CURRENCY_MISMATCH,
        PROVIDER_REFERENCE_MISMATCH,
        DUPLICATE_SETTLEMENT,
        CONFLICTING_EVIDENCE
    }

    record ReconciliationRunId(UUID value) {
        public ReconciliationRunId {
            ContractValues.id(value);
        }
    }

    record ReconciliationCommand(String providerCode, String runKey, Instant fromInclusive,
            Instant toExclusive, List<SettlementFileId> fileIds, Set<PaymentState> includedPaymentStates) {
        public ReconciliationCommand {
            ContractValues.token(providerCode, 64);
            ContractValues.token(runKey, 128);
            Objects.requireNonNull(fromInclusive);
            Objects.requireNonNull(toExclusive);
            if (!fromInclusive.isBefore(toExclusive)) {
                throw new IllegalArgumentException("reconciliation window must be non-empty");
            }
            Objects.requireNonNull(fileIds);
            fileIds = List.copyOf(fileIds);
            if (Set.copyOf(fileIds).size() != fileIds.size()) {
                throw new IllegalArgumentException("fileIds must be unique");
            }
            Objects.requireNonNull(includedPaymentStates);
            includedPaymentStates = Set.copyOf(includedPaymentStates);
            if (includedPaymentStates.isEmpty()) {
                throw new IllegalArgumentException("includedPaymentStates must not be empty");
            }
        }
    }

    record Finding(FindingKind kind, String findingKey, SettlementFileId fileId,
            UUID settlementRecordId, String paymentReference, String providerCorrelation,
            String settlementAmount, String settlementCurrency, String expectedAmount,
            String expectedCurrency) {
        public Finding {
            Objects.requireNonNull(kind);
            ContractValues.token(findingKey, 256);
        }
    }

    record ReconciliationResult(ReconciliationRunId runId, RunDisposition disposition,
            List<Finding> findings) {
        public ReconciliationResult {
            Objects.requireNonNull(runId);
            Objects.requireNonNull(disposition);
            findings = List.copyOf(findings);
        }
    }
}
