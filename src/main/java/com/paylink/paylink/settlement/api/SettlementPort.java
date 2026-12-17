package com.paylink.paylink.settlement.api;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference;
import com.paylink.paylink.shared.ContractValues;

/** Provider-neutral ingestion boundary for caller-normalized settlement evidence. */
public interface SettlementPort extends SettlementEvidencePort {
    ImportResult importFile(ImportCommand command, ActorContext actor);

    enum ImportDisposition { ACCEPTED, DUPLICATE, CONFLICT }

    record SettlementFileId(UUID value) {
        public SettlementFileId {
            ContractValues.id(value);
        }
    }

    record ImportResult(SettlementFileId fileId, ImportDisposition disposition, int recordCount) {
        public ImportResult {
            Objects.requireNonNull(fileId);
            Objects.requireNonNull(disposition);
            if (recordCount < 0) {
                throw new IllegalArgumentException("recordCount must not be negative");
            }
        }
    }

    /**
     * The caller supplies an opaque source identity and normalized records. No provider file
     * format or revision semantics are implied by this contract.
     */
    record ImportCommand(String providerCode, String sourceSystem, String sourceIdentity,
            byte[] originalContent, List<SettlementRecordInput> records) {
        public ImportCommand {
            ContractValues.token(providerCode, 64);
            ContractValues.token(sourceSystem, 64);
            ContractValues.token(sourceIdentity, 256);
            Objects.requireNonNull(originalContent);
            if (originalContent.length == 0) {
                throw new IllegalArgumentException("originalContent must not be empty");
            }
            originalContent = originalContent.clone();
            Objects.requireNonNull(records);
            records = List.copyOf(records);
            var recordNumbers = records.stream().map(SettlementRecordInput::recordNumber).toList();
            if (Set.copyOf(recordNumbers).size() != recordNumbers.size()) {
                throw new IllegalArgumentException("record numbers must be unique within a file");
            }
        }

        @Override
        public byte[] originalContent() {
            return originalContent.clone();
        }
    }

    /** One normalized record retains source row identity and all available external references. */
    record SettlementRecordInput(int recordNumber, Optional<PaymentReference> paymentReference,
            Optional<ProviderCorrelation> providerCorrelation, Optional<String> providerTransactionReference,
            BigDecimal amount, Currency currency) {
        public SettlementRecordInput {
            if (recordNumber < 1) {
                throw new IllegalArgumentException("recordNumber must be positive");
            }
            Objects.requireNonNull(paymentReference);
            Objects.requireNonNull(providerCorrelation);
            Objects.requireNonNull(providerTransactionReference)
                    .ifPresent(value -> ContractValues.token(value, 128));
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            if (amount.signum() <= 0 || amount.precision() > 38 || amount.scale() > 18
                    || amount.precision() - amount.scale() > 20) {
                throw new IllegalArgumentException("amount must be positive and exactly storable");
            }
            if (paymentReference.isEmpty() && providerCorrelation.isEmpty()
                    && providerTransactionReference.isEmpty()) {
                throw new IllegalArgumentException("at least one payment or provider reference is required");
            }
        }

        public String currencyCode() {
            return currency.getCurrencyCode();
        }
    }

    record StoredSettlementRecord(UUID recordId, int recordNumber, Optional<PaymentReference> paymentReference,
            Optional<ProviderCorrelation> providerCorrelation, Optional<String> providerTransactionReference,
            BigDecimal amount, Currency currency, SettlementFileId fileId) {
        public StoredSettlementRecord {
            ContractValues.id(recordId);
            if (recordNumber < 1) {
                throw new IllegalArgumentException("recordNumber must be positive");
            }
            Objects.requireNonNull(paymentReference);
            Objects.requireNonNull(providerCorrelation);
            Objects.requireNonNull(providerTransactionReference);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(fileId);
        }
    }

    record FileEvidence(SettlementFileId fileId, String providerCode, String sourceSystem,
            String sourceIdentity, String contentFingerprint, String rawContentHash,
            List<StoredSettlementRecord> records) {
        public FileEvidence {
            Objects.requireNonNull(fileId);
            ContractValues.token(providerCode, 64);
            ContractValues.token(sourceSystem, 64);
            ContractValues.token(sourceIdentity, 256);
            ContractValues.token(contentFingerprint, 64);
            ContractValues.token(rawContentHash, 64);
            records = List.copyOf(records);
        }
    }
}
