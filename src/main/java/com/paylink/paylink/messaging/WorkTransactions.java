package com.paylink.paylink.messaging;

import java.util.List;
import java.util.UUID;

import com.paylink.paylink.notifications.application.NotificationTransactions;
import com.paylink.paylink.reconciliation.application.ReportRequests;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Database fences are independent of RabbitMQ connection and delivery lifetime. */
@Service
@ConditionalOnProperty(name = "paylink.broker.enabled", havingValue = "true")
public class WorkTransactions {
    private final JdbcTemplate jdbc;
    private final ReportRequests reports;
    private final NotificationTransactions notifications;

    public WorkTransactions(JdbcTemplate jdbc, ReportRequests reports, NotificationTransactions notifications) {
        this.jdbc = jdbc;
        this.reports = reports;
        this.notifications = notifications;
    }

    @Transactional
    public List<Work> claim(UUID lease) {
        return jdbc.query("""
                WITH due AS (
                    SELECT event_id FROM work_outbox
                    WHERE consumed_at IS NULL AND available_at <= now()
                    ORDER BY available_at, event_id LIMIT 128 FOR UPDATE SKIP LOCKED
                )
                UPDATE work_outbox w SET lease_id=?, attempts=attempts+1, available_at=now()+interval '30 seconds'
                FROM due WHERE w.event_id=due.event_id RETURNING w.event_id,w.topic
                """, (row, index) -> new Work(row.getObject(1, UUID.class), row.getString(2)), lease);
    }

    public void confirmed(UUID lease) {
        // Rescue even a confirmed message if the broker loses a queue before receipt.
        jdbc.update("""
                UPDATE work_outbox SET published_at=now(), lease_id=null, available_at=now()+interval '5 minutes'
                WHERE lease_id=?
                """, lease);
    }

    @Transactional
    public void receive(Work item) {
        // Taking the receipt and applying the effect are one transaction. Ignore unknown and duplicate IDs.
        if (jdbc.update("""
                UPDATE work_outbox SET consumed_at=clock_timestamp()
                WHERE event_id=? AND topic=? AND consumed_at IS NULL
                """, item.id(), item.topic()) == 0) {
            return;
        }
        switch (item.topic()) {
            case "notifications" -> notifications.authorizeDispatch(item.id());
            case "reconciliation" -> reports.process(item.id());
            default -> throw new IllegalArgumentException("Unsupported work type");
        }
    }

    public record Work(UUID id, String topic) { }
}
