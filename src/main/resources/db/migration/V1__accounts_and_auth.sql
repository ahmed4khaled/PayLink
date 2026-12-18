-- Accounts and Authentication (Sama).
CREATE TABLE accounts (
    account_id uuid PRIMARY KEY,
    normalized_phone varchar(32) NOT NULL UNIQUE CHECK (normalized_phone ~ '^[+]?[0-9]+$'),
    full_name text NOT NULL CHECK (btrim(full_name) <> ''),
    role varchar(16) NOT NULL CHECK (role IN ('CUSTOMER', 'AGENT', 'ADMIN', 'SUPPORT')),
    verification_level varchar(16) NOT NULL DEFAULT 'BASIC'
        CHECK (verification_level IN ('BASIC', 'VERIFIED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE account_credentials (
    account_id uuid PRIMARY KEY REFERENCES accounts (account_id) ON DELETE RESTRICT,
    password_hash text NOT NULL CHECK (btrim(password_hash) <> ''),
    changed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE login_sessions (
    session_id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES accounts (account_id) ON DELETE RESTRICT,
    token_digest bytea NOT NULL UNIQUE CHECK (octet_length(token_digest) > 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz CHECK (revoked_at >= created_at)
);
CREATE INDEX login_sessions_account_idx ON login_sessions (account_id);
CREATE INDEX login_sessions_active_expiry_idx ON login_sessions (expires_at) WHERE revoked_at IS NULL;

CREATE TABLE account_blocks (
    block_id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES accounts (account_id) ON DELETE RESTRICT,
    kind varchar(16) NOT NULL CHECK (kind IN ('MANUAL', 'VELOCITY')),
    reason_code varchar(64) NOT NULL CHECK (btrim(reason_code) <> ''),
    starts_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamptz CHECK (expires_at > starts_at),
    lifted_at timestamptz CHECK (lifted_at >= starts_at)
);
CREATE INDEX account_blocks_account_idx ON account_blocks (account_id, starts_at DESC);
