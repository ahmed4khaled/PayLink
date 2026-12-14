ALTER TABLE login_sessions
    ADD COLUMN last_activity_at timestamptz;

UPDATE login_sessions SET last_activity_at = created_at;

ALTER TABLE login_sessions
    ALTER COLUMN last_activity_at SET NOT NULL,
    ALTER COLUMN last_activity_at SET DEFAULT CURRENT_TIMESTAMP;

CREATE INDEX login_sessions_active_account_idx
    ON login_sessions (account_id, last_activity_at)
    WHERE revoked_at IS NULL;
