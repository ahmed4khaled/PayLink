CREATE TABLE settlement_files (
    file_id uuid PRIMARY KEY,
    provider_code varchar(64) NOT NULL CHECK (provider_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    source_system varchar(64) NOT NULL CHECK (source_system ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    source_identity varchar(256) NOT NULL CHECK (btrim(source_identity) <> ''),
    raw_content bytea NOT NULL CHECK (octet_length(raw_content) > 0),
    raw_content_hash char(64) NOT NULL CHECK (raw_content_hash ~ '^[0-9a-f]{64}$'),
    content_fingerprint char(64) NOT NULL CHECK (content_fingerprint ~ '^[0-9a-f]{64}$'),
    record_count integer NOT NULL CHECK (record_count >= 0),
    processing_status varchar(16) NOT NULL DEFAULT 'IMPORTED'
        CHECK (processing_status IN ('IMPORTED', 'RECONCILED')),
    received_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (provider_code, source_system, source_identity)
);

CREATE FUNCTION paylink_settlement_file_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.file_id, OLD.provider_code, OLD.source_system, OLD.source_identity, OLD.raw_content,
           OLD.raw_content_hash, OLD.content_fingerprint, OLD.record_count, OLD.received_at)
       IS DISTINCT FROM
       ROW(NEW.file_id, NEW.provider_code, NEW.source_system, NEW.source_identity, NEW.raw_content,
           NEW.raw_content_hash, NEW.content_fingerprint, NEW.record_count, NEW.received_at) THEN
        RAISE EXCEPTION 'settlement file evidence is immutable' USING ERRCODE = '55000';
    END IF;
    IF OLD.processing_status <> 'IMPORTED' OR NEW.processing_status <> 'RECONCILED' THEN
        RAISE EXCEPTION 'invalid settlement file status transition' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER settlement_files_immutable
    BEFORE UPDATE ON settlement_files FOR EACH ROW EXECUTE FUNCTION paylink_settlement_file_guard();
CREATE TRIGGER settlement_files_preserve_history
    BEFORE DELETE OR TRUNCATE ON settlement_files
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE settlement_records (
    settlement_record_id uuid PRIMARY KEY,
    file_id uuid NOT NULL REFERENCES settlement_files (file_id) ON DELETE RESTRICT,
    record_number integer NOT NULL CHECK (record_number > 0),
    payment_reference varchar(64),
    provider_correlation varchar(64),
    provider_transaction_reference varchar(128),
    amount numeric(38,18) NOT NULL CHECK (amount > 0 AND amount <> 'NaN'::numeric),
    currency char(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    record_fingerprint char(64) NOT NULL CHECK (record_fingerprint ~ '^[0-9a-f]{64}$'),
    UNIQUE (file_id, record_number),
    CHECK (payment_reference IS NOT NULL OR provider_correlation IS NOT NULL
        OR provider_transaction_reference IS NOT NULL)
);
CREATE INDEX settlement_records_payment_reference_idx ON settlement_records (payment_reference)
    WHERE payment_reference IS NOT NULL;
CREATE INDEX settlement_records_provider_correlation_idx ON settlement_records (provider_correlation)
    WHERE provider_correlation IS NOT NULL;
CREATE TRIGGER settlement_records_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON settlement_records
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE settlement_file_conflicts (
    conflict_id uuid PRIMARY KEY,
    provider_code varchar(64) NOT NULL,
    source_system varchar(64) NOT NULL,
    source_identity varchar(256) NOT NULL,
    existing_file_id uuid NOT NULL REFERENCES settlement_files (file_id) ON DELETE RESTRICT,
    attempted_content bytea NOT NULL CHECK (octet_length(attempted_content) > 0),
    attempted_content_fingerprint char(64) NOT NULL CHECK (attempted_content_fingerprint ~ '^[0-9a-f]{64}$'),
    attempted_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (provider_code, source_system, source_identity)
        REFERENCES settlement_files (provider_code, source_system, source_identity) ON DELETE RESTRICT
);
CREATE TRIGGER settlement_file_conflicts_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON settlement_file_conflicts
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE reconciliation_runs (
    run_id uuid PRIMARY KEY,
    provider_code varchar(64) NOT NULL CHECK (provider_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    run_key varchar(128) NOT NULL CHECK (run_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    run_fingerprint char(64) NOT NULL CHECK (run_fingerprint ~ '^[0-9a-f]{64}$'),
    from_inclusive timestamptz NOT NULL,
    to_exclusive timestamptz NOT NULL,
    result_count integer NOT NULL CHECK (result_count >= 0),
    completed_at timestamptz NOT NULL,
    CHECK (from_inclusive < to_exclusive),
    UNIQUE (provider_code, run_key)
);
CREATE TRIGGER reconciliation_runs_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON reconciliation_runs
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE reconciliation_results (
    result_id uuid PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES reconciliation_runs (run_id) ON DELETE RESTRICT,
    finding_key varchar(256) NOT NULL CHECK (btrim(finding_key) <> ''),
    finding_kind varchar(40) NOT NULL CHECK (finding_kind IN (
        'EXACT_MATCH', 'UNMATCHED_SETTLEMENT', 'MISSING_SETTLEMENT', 'AMOUNT_MISMATCH',
        'CURRENCY_MISMATCH', 'PROVIDER_REFERENCE_MISMATCH', 'DUPLICATE_SETTLEMENT',
        'CONFLICTING_EVIDENCE')),
    file_id uuid REFERENCES settlement_files (file_id) ON DELETE RESTRICT,
    settlement_record_id uuid REFERENCES settlement_records (settlement_record_id) ON DELETE RESTRICT,
    payment_reference varchar(64),
    provider_correlation varchar(64),
    settlement_amount numeric(38,18),
    settlement_currency char(3),
    expected_amount numeric(38,18),
    expected_currency char(3),
    CHECK ((settlement_amount IS NULL) = (settlement_currency IS NULL)),
    CHECK ((expected_amount IS NULL) = (expected_currency IS NULL)),
    UNIQUE (run_id, finding_key)
);
CREATE INDEX reconciliation_results_run_idx ON reconciliation_results (run_id, finding_kind);
CREATE TRIGGER reconciliation_results_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON reconciliation_results
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TABLE reconciliation_run_conflicts (
    conflict_id uuid PRIMARY KEY,
    provider_code varchar(64) NOT NULL,
    run_key varchar(128) NOT NULL,
    existing_run_id uuid NOT NULL REFERENCES reconciliation_runs (run_id) ON DELETE RESTRICT,
    attempted_fingerprint char(64) NOT NULL CHECK (attempted_fingerprint ~ '^[0-9a-f]{64}$'),
    attempted_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (provider_code, run_key)
        REFERENCES reconciliation_runs (provider_code, run_key) ON DELETE RESTRICT
);
CREATE TRIGGER reconciliation_run_conflicts_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON reconciliation_run_conflicts
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
