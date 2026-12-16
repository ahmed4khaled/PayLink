CREATE TABLE payment_notification_outcomes (
    payment_id uuid PRIMARY KEY,
    event_id uuid NOT NULL,
    payment_reference varchar(64) NOT NULL CHECK (btrim(payment_reference) <> ''),
    recipient_account_id uuid NOT NULL,
    outcome varchar(16) NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILURE')),
    confirmed_total numeric(18, 2) NOT NULL CHECK (
        confirmed_total > 0 AND confirmed_total <> 'NaN'::numeric),
    currency varchar(3) NOT NULL CHECK (currency = 'EGP'),
    message varchar(500) NOT NULL CHECK (btrim(message) <> ''),
    occurred_at timestamptz NOT NULL,
    correlation_id uuid NOT NULL
);

CREATE TABLE notification_deliveries (
    notification_id uuid PRIMARY KEY,
    event_id uuid NOT NULL,
    payment_id uuid NOT NULL REFERENCES payment_notification_outcomes (payment_id) ON DELETE CASCADE,
    payment_reference varchar(64) NOT NULL CHECK (btrim(payment_reference) <> ''),
    recipient_account_id uuid NOT NULL,
    outcome varchar(16) NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILURE')),
    channel varchar(8) NOT NULL CHECK (channel IN ('SMS', 'PUSH', 'EMAIL')),
    confirmed_total numeric(18, 2) NOT NULL CHECK (confirmed_total > 0 AND confirmed_total <> 'NaN'::numeric),
    currency varchar(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    message varchar(500) NOT NULL CHECK (btrim(message) <> ''),
    delivery_state varchar(16) NOT NULL CHECK (delivery_state IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    created_at timestamptz NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    sent_at timestamptz,
    failure_class varchar(64) CHECK (failure_class IS NULL OR failure_class ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    lease_token uuid,
    lease_until timestamptz,
    correlation_id uuid NOT NULL,
    CONSTRAINT notification_outcome_channel_uq UNIQUE (payment_id, outcome, channel),
    CONSTRAINT notification_processing_lease_ck CHECK (
        (delivery_state = 'PROCESSING' AND lease_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (delivery_state <> 'PROCESSING' AND lease_token IS NULL AND lease_until IS NULL)
    ),
    CONSTRAINT notification_sent_timestamp_ck CHECK (
        (delivery_state = 'SENT' AND sent_at IS NOT NULL)
        OR (delivery_state <> 'SENT' AND sent_at IS NULL)
    )
);

CREATE INDEX notification_dispatch_idx
    ON notification_deliveries (next_attempt_at, created_at, notification_id)
    WHERE delivery_state = 'PENDING';

CREATE INDEX notification_lease_idx
    ON notification_deliveries (lease_until, created_at, notification_id)
    WHERE delivery_state = 'PROCESSING';

CREATE TABLE notification_delivery_attempts (
    attempt_id uuid PRIMARY KEY,
    notification_id uuid NOT NULL REFERENCES notification_deliveries (notification_id) ON DELETE CASCADE,
    attempt_number integer NOT NULL CHECK (attempt_number > 0),
    started_at timestamptz NOT NULL,
    completed_at timestamptz,
    result varchar(24) CHECK (result IS NULL OR result IN (
        'DELIVERED', 'RETRYABLE_FAILURE', 'PERMANENT_FAILURE', 'UNCERTAIN')),
    failure_class varchar(64) CHECK (failure_class IS NULL OR failure_class ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    CONSTRAINT notification_attempt_number_uq UNIQUE (notification_id, attempt_number),
    CONSTRAINT notification_attempt_result_ck CHECK (
        (completed_at IS NULL AND result IS NULL)
        OR (completed_at IS NOT NULL AND result IS NOT NULL)
    )
);

CREATE INDEX notification_attempt_history_idx
    ON notification_delivery_attempts (notification_id, attempt_number);
