package com.paylink.paylink.integration.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

import com.paylink.paylink.integration.api.BillerCallbackPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CallbackReceiptService implements BillerCallbackPort {
    private static final String INSERT_WITH_EVENT = """
            INSERT INTO biller_callback_receipts
                (receipt_id, provider_code, provider_correlation, payment_reference,
                 event_id, provider_transaction_reference, event_kind, reason_code,
                 occurred_at, evidence_reference, fingerprint)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (provider_code, event_id) WHERE event_id IS NOT NULL DO NOTHING
            """;

    private static final String INSERT_WITHOUT_EVENT = """
            INSERT INTO biller_callback_receipts
                (receipt_id, provider_code, provider_correlation, payment_reference,
                 event_id, provider_transaction_reference, event_kind, reason_code,
                 occurred_at, evidence_reference, fingerprint)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (provider_code, provider_correlation) WHERE event_id IS NULL DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public CallbackReceiptService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public CallbackDisposition record(CallbackPayload payload) {
        var fingerprint = fingerprint(payload);
        var occurredAt = payload.occurredAt()
                .map(instant -> instant.atOffset(ZoneOffset.UTC))
                .orElse(null);
        var paymentReference = payload.paymentReference().orElse(null);
        var eventId = payload.eventId().orElse(null);
        var transactionReference = payload.providerTransactionReference().orElse(null);
        var evidenceReference = payload.evidence().map(evidence -> evidence.reference()).orElse(null);

        int inserted;
        if (eventId != null) {
            inserted = jdbc.update(INSERT_WITH_EVENT, UUID.randomUUID(),
                    payload.providerCode(), payload.correlation().value(), paymentReference,
                    eventId, transactionReference, payload.kind().name(), payload.reasonCode(),
                    occurredAt, evidenceReference, fingerprint);
        } else {
            inserted = jdbc.update(INSERT_WITHOUT_EVENT, UUID.randomUUID(),
                    payload.providerCode(), payload.correlation().value(), paymentReference,
                    null, transactionReference, payload.kind().name(), payload.reasonCode(),
                    occurredAt, evidenceReference, fingerprint);
        }

        if (inserted == 1) {
            return CallbackDisposition.ACCEPTED;
        }

        var existingFingerprint = eventId != null
                ? jdbc.queryForObject("""
                        SELECT fingerprint FROM biller_callback_receipts
                        WHERE provider_code = ? AND event_id = ?
                        """, String.class, payload.providerCode(), eventId)
                : jdbc.queryForObject("""
                        SELECT fingerprint FROM biller_callback_receipts
                        WHERE provider_code = ? AND provider_correlation = ? AND event_id IS NULL
                        """, String.class, payload.providerCode(), payload.correlation().value());
        return fingerprint.equals(existingFingerprint)
                ? CallbackDisposition.DUPLICATE : CallbackDisposition.CONFLICT;
    }

    static String fingerprint(CallbackPayload payload) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            update(digest, payload.providerCode());
            update(digest, payload.correlation().value());
            updateOptional(digest, payload.paymentReference());
            updateOptional(digest, payload.eventId());
            updateOptional(digest, payload.providerTransactionReference());
            update(digest, payload.kind().name());
            update(digest, payload.reasonCode());
            updateOptional(digest, payload.occurredAt().map(instant -> instant.toString()));
            updateOptional(digest, payload.evidence().map(evidence -> evidence.reference()));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void updateOptional(MessageDigest digest, java.util.Optional<String> value) {
        update(digest, value.orElse(""));
    }

    private static void update(MessageDigest digest, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(String.valueOf(bytes.length).getBytes(StandardCharsets.US_ASCII));
        digest.update((byte) ':');
        digest.update(bytes);
    }
}
