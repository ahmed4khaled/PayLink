-- Integration callback evidence. This table records normalized observations only.
-- It does not apply Payment transitions or create wallet movements.
CREATE TABLE biller_callback_receipts (
    receipt_id uuid PRIMARY KEY,
    provider_code varchar(64) NOT NULL CHECK (btrim(provider_code) <> ''),
    provider_correlation varchar(64) NOT NULL CHECK (btrim(provider_correlation) <> ''),
    payment_reference varchar(64),
    event_id varchar(128),
    provider_transaction_reference varchar(128),
    event_kind varchar(32) NOT NULL,
    reason_code varchar(64) NOT NULL CHECK (btrim(reason_code) <> ''),
    occurred_at timestamptz,
    evidence_reference varchar(128),
    fingerprint char(64) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX biller_callback_event_uk
    ON biller_callback_receipts (provider_code, event_id)
    WHERE event_id IS NOT NULL;
CREATE UNIQUE INDEX biller_callback_correlation_uk
    ON biller_callback_receipts (provider_code, provider_correlation)
    WHERE event_id IS NULL;
CREATE INDEX biller_callback_correlation_idx
    ON biller_callback_receipts (provider_code, provider_correlation);

CREATE TRIGGER biller_callback_receipts_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON biller_callback_receipts
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
