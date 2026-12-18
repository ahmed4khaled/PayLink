package com.paylink.paylink.reconciliation.application;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import com.paylink.paylink.auth.api.ActorContext.Authenticated;
import com.paylink.paylink.shared.AccountIdentity.AccountRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportQuery {
    private final JdbcTemplate jdbc;

    public ReportQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<Difference> differences(UUID runId, Authenticated actor) {
        if (actor.role() != AccountRole.SUPPORT) {
            throw new SecurityException("Support required");
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM reconciliation_runs "
                + "WHERE run_id = ?)", Boolean.class, runId))) {
            throw new NoSuchElementException("Unknown reconciliation run");
        }
        return jdbc.query("""
                SELECT result_id, finding_kind, payment_reference FROM reconciliation_results
                WHERE run_id = ? AND finding_kind <> 'EXACT_MATCH' ORDER BY finding_kind, result_id
                """, (row, index) -> new Difference(row.getObject(1, UUID.class), row.getString(2),
                        row.getString(3)), runId);
    }

    public record Difference(UUID resultId, String kind, String paymentReference) { }
}
