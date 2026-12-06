-- Payment and Fraud (Ahmed). Quote snapshots retain accepted price and routing evidence.
CREATE TABLE payment_quotes (
    quote_id uuid PRIMARY KEY,
    payer_account_id uuid NOT NULL REFERENCES accounts (account_id) ON DELETE RESTRICT,
    service_id uuid NOT NULL,
    biller_id uuid NOT NULL,
    biller_code varchar(64) NOT NULL CHECK (biller_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    provider_service_code varchar(64) NOT NULL CHECK (provider_service_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    subscriber_fields jsonb NOT NULL
        CHECK (jsonb_typeof(subscriber_fields) = 'object' AND subscriber_fields <> '{}'::jsonb),
    principal numeric(18,2) NOT NULL CHECK (principal > 0 AND principal <> 'NaN'::numeric),
    fee numeric(18,2) NOT NULL CHECK (fee >= 0 AND fee <> 'NaN'::numeric),
    total numeric(18,2) NOT NULL CHECK (total = principal + fee),
    currency char(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    pricing_business_date date NOT NULL,
    pricing_evidence_ref varchar(128) NOT NULL CHECK (btrim(pricing_evidence_ref) <> ''),
    inquiry_evidence_ref varchar(128) NOT NULL CHECK (btrim(inquiry_evidence_ref) <> ''),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    FOREIGN KEY (service_id, biller_id) REFERENCES biller_services (service_id, biller_id) ON DELETE RESTRICT,
    UNIQUE (quote_id, payer_account_id, biller_id)
);
CREATE INDEX payment_quotes_payer_idx ON payment_quotes (payer_account_id);
CREATE INDEX payment_quotes_service_idx ON payment_quotes (service_id, biller_id);

CREATE TRIGGER payment_quotes_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_quotes
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE payments (
    payment_id uuid PRIMARY KEY,
    public_reference varchar(64) NOT NULL UNIQUE CHECK (public_reference ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    payer_account_id uuid NOT NULL,
    payer_wallet_id uuid NOT NULL,
    quote_id uuid NOT NULL,
    biller_id uuid NOT NULL,
    idempotency_key varchar(128) NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    fingerprint_version smallint CHECK (fingerprint_version > 0),
    request_fingerprint bytea CHECK (octet_length(request_fingerprint) > 0),
    status varchar(16) NOT NULL DEFAULT 'INITIATED'
        CHECK (status IN ('INITIATED', 'FUNDS_HELD', 'SENT_TO_BILLER', 'UNKNOWN',
                          'COMPLETED', 'FAILED', 'REFUNDED', 'REJECTED')),
    provider_correlation varchar(64) CHECK (provider_correlation ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    dispatch_claimed_at timestamptz,
    result_code varchar(64) CHECK (btrim(result_code) <> ''),
    receipt_reference varchar(128) CHECK (btrim(receipt_reference) <> ''),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (payer_wallet_id, payer_account_id) REFERENCES wallets (wallet_id, account_id) ON DELETE RESTRICT,
    FOREIGN KEY (quote_id, payer_account_id, biller_id)
        REFERENCES payment_quotes (quote_id, payer_account_id, biller_id) ON DELETE RESTRICT,
    CONSTRAINT payments_payer_idempotency_uk UNIQUE (payer_account_id, idempotency_key),
    UNIQUE (biller_id, provider_correlation),
    UNIQUE (payment_id, payer_account_id),
    CHECK ((fingerprint_version IS NULL) = (request_fingerprint IS NULL)),
    CHECK (receipt_reference IS NULL OR status = 'COMPLETED')
);
CREATE INDEX payments_wallet_idx ON payments (payer_wallet_id, payer_account_id);
CREATE INDEX payments_quote_idx ON payments (quote_id, payer_account_id, biller_id);
CREATE INDEX payments_payer_time_idx ON payments (payer_account_id, created_at);

CREATE FUNCTION paylink_reject_payment_identity_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.payment_id, OLD.public_reference, OLD.payer_account_id, OLD.payer_wallet_id,
           OLD.quote_id, OLD.biller_id, OLD.idempotency_key, OLD.created_at)
       IS DISTINCT FROM
       ROW(NEW.payment_id, NEW.public_reference, NEW.payer_account_id, NEW.payer_wallet_id,
           NEW.quote_id, NEW.biller_id, NEW.idempotency_key, NEW.created_at) THEN
        RAISE EXCEPTION 'payment admission identity is immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER payments_immutable_identity BEFORE UPDATE ON payments
    FOR EACH ROW EXECUTE FUNCTION paylink_reject_payment_identity_change();
CREATE TRIGGER payments_preserve_history
    BEFORE DELETE OR TRUNCATE ON payments
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE payment_status_history (
    payment_id uuid NOT NULL REFERENCES payments (payment_id) ON DELETE RESTRICT,
    sequence_no integer NOT NULL CHECK (sequence_no > 0),
    from_status varchar(16)
        CHECK (from_status IN ('INITIATED', 'FUNDS_HELD', 'SENT_TO_BILLER', 'UNKNOWN',
                              'COMPLETED', 'FAILED', 'REFUNDED', 'REJECTED')),
    to_status varchar(16) NOT NULL
        CHECK (to_status IN ('INITIATED', 'FUNDS_HELD', 'SENT_TO_BILLER', 'UNKNOWN',
                            'COMPLETED', 'FAILED', 'REFUNDED', 'REJECTED')),
    reason_code varchar(64) NOT NULL CHECK (btrim(reason_code) <> ''),
    evidence_ref varchar(128) CHECK (btrim(evidence_ref) <> ''),
    occurred_at timestamptz NOT NULL,
    PRIMARY KEY (payment_id, sequence_no),
    CHECK ((from_status IS NULL AND sequence_no = 1 AND to_status = 'INITIATED')
        OR (from_status IS NOT NULL AND from_status <> to_status))
);

CREATE TRIGGER payment_status_history_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_status_history
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE status_inquiry_attempts (
    payment_id uuid NOT NULL REFERENCES payments (payment_id) ON DELETE RESTRICT,
    attempt_no integer NOT NULL CHECK (attempt_no > 0),
    due_at timestamptz NOT NULL,
    lease_until timestamptz,
    started_at timestamptz,
    finished_at timestamptz,
    outcome varchar(24) CHECK (outcome IN ('CONFIRMED', 'DEFINITIVELY_FAILED', 'PENDING', 'UNCERTAIN')),
    reason_code varchar(64) CHECK (btrim(reason_code) <> ''),
    evidence_ref varchar(128) CHECK (btrim(evidence_ref) <> ''),
    PRIMARY KEY (payment_id, attempt_no),
    CHECK ((finished_at IS NULL AND outcome IS NULL)
        OR (finished_at IS NOT NULL AND started_at IS NOT NULL AND finished_at >= started_at
            AND outcome IS NOT NULL AND reason_code IS NOT NULL)),
    CHECK (outcome NOT IN ('CONFIRMED', 'DEFINITIVELY_FAILED') OR evidence_ref IS NOT NULL)
);
CREATE INDEX status_inquiry_attempts_due_idx ON status_inquiry_attempts (due_at, lease_until)
    WHERE finished_at IS NULL;

CREATE TABLE payment_attempts (
    attempt_id uuid PRIMARY KEY,
    payment_id uuid NOT NULL UNIQUE,
    payer_account_id uuid NOT NULL,
    attempted_at timestamptz NOT NULL,
    FOREIGN KEY (payment_id, payer_account_id) REFERENCES payments (payment_id, payer_account_id) ON DELETE RESTRICT
);
CREATE INDEX payment_attempts_payer_time_idx ON payment_attempts (payer_account_id, attempted_at);
