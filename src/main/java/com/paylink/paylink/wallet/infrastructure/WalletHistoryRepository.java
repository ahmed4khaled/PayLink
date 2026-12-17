package com.paylink.paylink.wallet.infrastructure;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.wallet.api.WalletPort.MovementCursor;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only ledger projection for one wallet, ordered by a stable timestamp and movement ID cursor. */
@Repository
@Lazy
class WalletHistoryRepository {
    private final JdbcTemplate jdbc;

    WalletHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> findPage(UUID walletId, Optional<MovementCursor> before, int limit) {
        StringBuilder sql = new StringBuilder("""
                select movement.movement_id, movement.kind, movement.occurred_at,
                    coalesce(sum(case when account.kind = 'AVAILABLE' then entry.signed_amount else 0 end), 0)
                        as available_change,
                    coalesce(sum(case when account.kind = 'HELD' then entry.signed_amount else 0 end), 0)
                        as held_change
                from financial_movements movement
                join ledger_entries entry on entry.movement_id = movement.movement_id
                join ledger_accounts account on account.ledger_account_id = entry.ledger_account_id
                where account.wallet_id = ? and movement.finalized = true
                """);
        List<Object> parameters = new ArrayList<>();
        parameters.add(walletId);
        before.ifPresent(cursor -> {
            sql.append(" and (movement.occurred_at < ? or (movement.occurred_at = ? and movement.movement_id < ?))");
            OffsetDateTime timestamp = cursor.occurredAt().atOffset(ZoneOffset.UTC);
            parameters.add(timestamp);
            parameters.add(timestamp);
            parameters.add(cursor.movementId());
        });
        sql.append(" group by movement.movement_id, movement.kind, movement.occurred_at")
                .append(" order by movement.occurred_at desc, movement.movement_id desc limit ?");
        parameters.add(limit);
        return jdbc.query(sql.toString(), (result, row) -> new Row(result.getObject("movement_id", UUID.class),
                result.getString("kind"), result.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                result.getBigDecimal("available_change"), result.getBigDecimal("held_change")),
                parameters.toArray());
    }

    record Row(UUID movementId, String kind, java.time.Instant occurredAt,
            BigDecimal availableChange, BigDecimal heldChange) { }
}
