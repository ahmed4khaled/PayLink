-- Messages contain only UUIDs. Consumer effects and consumed_at share a transaction.
CREATE TABLE work_outbox (
    event_id uuid PRIMARY KEY,
    topic text NOT NULL CHECK (topic IN ('notifications', 'reconciliation')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    lease_id uuid,
    available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    attempts integer NOT NULL DEFAULT 0,
    published_at timestamptz,
    consumed_at timestamptz
);
CREATE INDEX work_outbox_due_idx ON work_outbox (available_at, event_id)
    WHERE consumed_at IS NULL;
CREATE INDEX work_outbox_lease_idx ON work_outbox (lease_id) WHERE lease_id IS NOT NULL;
CREATE INDEX payment_recovery_status_idx ON payments(status, created_at, payment_id);

CREATE TABLE reconciliation_requests (
    event_id uuid PRIMARY KEY REFERENCES work_outbox(event_id),
    provider_code text NOT NULL,
    run_key text NOT NULL,
    from_inclusive timestamptz NOT NULL,
    to_exclusive timestamptz NOT NULL CHECK (to_exclusive > from_inclusive),
    file_ids text NOT NULL,
    included_states text NOT NULL,
    run_id uuid REFERENCES reconciliation_runs(run_id),
    disposition text
);

ALTER TABLE notification_deliveries ADD COLUMN ready boolean NOT NULL DEFAULT true;
CREATE INDEX notification_ready_idx ON notification_deliveries (created_at, notification_id)
    WHERE ready AND delivery_state IN ('PENDING', 'PROCESSING');
CREATE INDEX notification_event_idx ON notification_deliveries (event_id);
