CREATE TABLE account_verification_events (
    event_id uuid PRIMARY KEY,
    account_id uuid NOT NULL UNIQUE REFERENCES accounts (account_id) ON DELETE RESTRICT,
    evidence_reference varchar(128) NOT NULL CHECK (btrim(evidence_reference) <> ''),
    verified_at timestamptz NOT NULL,
    verified_by_account_id uuid NOT NULL REFERENCES accounts (account_id) ON DELETE RESTRICT,
    CONSTRAINT account_verification_not_self CHECK (account_id <> verified_by_account_id)
);

CREATE INDEX account_verification_events_verified_by_idx
    ON account_verification_events (verified_by_account_id, verified_at DESC);
