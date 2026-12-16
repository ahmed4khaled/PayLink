CREATE TABLE login_failures (
    account_id uuid PRIMARY KEY REFERENCES accounts (account_id) ON DELETE CASCADE,
    failed_attempts integer NOT NULL CHECK (failed_attempts > 0),
    locked_until timestamptz,
    updated_at timestamptz NOT NULL,
    CONSTRAINT login_failure_lock_expiry_after_update
        CHECK (locked_until IS NULL OR locked_until > updated_at)
);

CREATE INDEX login_failures_locked_until_idx
    ON login_failures (locked_until)
    WHERE locked_until IS NOT NULL;
