-- Accounts block history metadata. Nullable actor fields preserve legacy velocity rows.
ALTER TABLE account_blocks
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN created_by_account_id uuid REFERENCES accounts (account_id) ON DELETE RESTRICT,
    ADD COLUMN lifted_by_account_id uuid REFERENCES accounts (account_id) ON DELETE RESTRICT,
    ADD COLUMN lift_reason_code varchar(64) CHECK (lift_reason_code IS NULL OR btrim(lift_reason_code) <> ''),
    ADD COLUMN source_reference varchar(128) CHECK (source_reference IS NULL OR btrim(source_reference) <> '');

CREATE INDEX account_blocks_history_idx ON account_blocks (account_id, created_at DESC, block_id DESC);
