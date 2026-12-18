-- Audit (Ahmed). References are safe identifiers, not payloads.
CREATE TABLE audit_log_entries (
    fact_id uuid PRIMARY KEY,
    actor_type varchar(16) NOT NULL,
    actor_account_id uuid REFERENCES accounts (account_id) ON DELETE RESTRICT,
    actor_component varchar(64),
    action varchar(64) NOT NULL CHECK (btrim(action) <> ''),
    reason_code varchar(64) NOT NULL CHECK (btrim(reason_code) <> ''),
    source_module varchar(64) NOT NULL CHECK (btrim(source_module) <> ''),
    object_reference varchar(128) NOT NULL CHECK (btrim(object_reference) <> ''),
    occurred_at timestamptz NOT NULL,
    correlation_id uuid NOT NULL,
    movement_id uuid REFERENCES financial_movements (movement_id) ON DELETE RESTRICT,
    CHECK ((actor_type = 'AUTHENTICATED' AND actor_account_id IS NOT NULL AND actor_component IS NULL)
        OR (actor_type = 'SYSTEM' AND actor_account_id IS NULL
            AND actor_component IS NOT NULL AND btrim(actor_component) <> ''))
);
CREATE INDEX audit_actor_time_idx ON audit_log_entries (actor_account_id, occurred_at DESC)
    WHERE actor_account_id IS NOT NULL;
CREATE INDEX audit_movement_idx ON audit_log_entries (movement_id) WHERE movement_id IS NOT NULL;
CREATE INDEX audit_object_time_idx ON audit_log_entries (source_module, object_reference, occurred_at DESC);
CREATE INDEX audit_correlation_idx ON audit_log_entries (correlation_id);
CREATE INDEX audit_time_idx ON audit_log_entries (occurred_at DESC);

CREATE TRIGGER audit_log_entries_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON audit_log_entries
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
