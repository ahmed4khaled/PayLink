package com.paylink.paylink.payments.infrastructure;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.payments.api.PaymentReconciliationPort;
import com.paylink.paylink.payments.api.PaymentReconciliationPort.PaymentSnapshot;
import com.paylink.paylink.payments.api.PaymentUseCases.PaymentState;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Payment-owned read adapter; the reconciliation module cannot query Payment persistence directly. */
@Repository
public class PaymentReconciliationAdapter implements PaymentReconciliationPort {
    private final JdbcTemplate jdbc;

    public PaymentReconciliationAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentSnapshot> findInWindow(String providerCode, Instant fromInclusive, Instant toExclusive,
            Set<PaymentState> includedStates) {
        if (includedStates.isEmpty()) {
            return List.of();
        }
        var statePlaceholders = String.join(", ", java.util.Collections.nCopies(includedStates.size(), "?"));
        var sql = """
                SELECT p.public_reference, b.code AS provider_code, p.provider_correlation, p.status,
                       q.principal, q.currency, p.created_at
                FROM payments p
                JOIN payment_quotes q ON q.quote_id = p.quote_id
                JOIN billers b ON b.biller_id = p.biller_id
                WHERE b.code = ? AND p.created_at >= ? AND p.created_at < ?
                  AND p.status IN (%s)
                ORDER BY p.created_at, p.public_reference
                """.formatted(statePlaceholders);
        var parameters = new java.util.ArrayList<Object>();
        parameters.add(providerCode);
        parameters.add(fromInclusive.atOffset(ZoneOffset.UTC));
        parameters.add(toExclusive.atOffset(ZoneOffset.UTC));
        includedStates.stream().map(Enum::name).sorted().forEach(parameters::add);
        return jdbc.query(sql, (rs, rowNum) -> new PaymentSnapshot(
                new com.paylink.paylink.payments.api.PaymentUseCases.PaymentReference(
                        rs.getString("public_reference")),
                rs.getString("provider_code"),
                Optional.ofNullable(rs.getString("provider_correlation")).map(ProviderCorrelation::new),
                PaymentState.valueOf(rs.getString("status")),
                rs.getBigDecimal("principal"),
                java.util.Currency.getInstance(rs.getString("currency").trim()),
                rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()),
                parameters.toArray());
    }
}
