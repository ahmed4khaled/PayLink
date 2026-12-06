-- Wallet and Ledger (Sama). All posted amounts are in EGP.
CREATE TABLE wallets (
    wallet_id uuid PRIMARY KEY,
    account_id uuid NOT NULL UNIQUE REFERENCES accounts (account_id) ON DELETE RESTRICT,
    currency char(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (wallet_id, account_id)
);

CREATE TABLE ledger_accounts (
    ledger_account_id uuid PRIMARY KEY,
    wallet_id uuid REFERENCES wallets (wallet_id) ON DELETE RESTRICT,
    kind varchar(16) NOT NULL,
    system_code varchar(64),
    currency char(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    CHECK ((kind IN ('AVAILABLE', 'HELD') AND wallet_id IS NOT NULL AND system_code IS NULL)
        OR (kind IN ('CARD_CLEARING', 'BILLER_PAYABLE', 'FEE_INCOME') AND wallet_id IS NULL
            AND system_code IS NOT NULL AND btrim(system_code) <> ''))
);
CREATE UNIQUE INDEX ledger_accounts_wallet_bucket_uk ON ledger_accounts (wallet_id, kind)
    WHERE wallet_id IS NOT NULL;
CREATE UNIQUE INDEX ledger_accounts_system_code_uk ON ledger_accounts (system_code)
    WHERE system_code IS NOT NULL;

CREATE TABLE top_ups (
    top_up_id uuid PRIMARY KEY,
    destination_wallet_id uuid NOT NULL REFERENCES wallets (wallet_id) ON DELETE RESTRICT,
    source_agent_wallet_id uuid REFERENCES wallets (wallet_id) ON DELETE RESTRICT,
    kind varchar(16) NOT NULL,
    merchant_reference varchar(128),
    transfer_key varchar(128),
    amount numeric(18,2) NOT NULL CHECK (amount > 0 AND amount <> 'NaN'::numeric),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'DECLINED', 'UNKNOWN')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (top_up_id, destination_wallet_id, kind),
    UNIQUE (merchant_reference),
    UNIQUE (source_agent_wallet_id, transfer_key),
    CHECK ((kind = 'CARD_TOP_UP' AND merchant_reference IS NOT NULL AND btrim(merchant_reference) <> ''
            AND source_agent_wallet_id IS NULL AND transfer_key IS NULL)
        OR (kind = 'CASH_TOP_UP' AND merchant_reference IS NULL AND source_agent_wallet_id IS NOT NULL
            AND source_agent_wallet_id <> destination_wallet_id
            AND transfer_key IS NOT NULL AND btrim(transfer_key) <> ''))
);
CREATE INDEX top_ups_destination_idx ON top_ups (destination_wallet_id);

CREATE TABLE financial_movements (
    movement_id uuid PRIMARY KEY,
    operation_key varchar(128) NOT NULL UNIQUE CHECK (operation_key ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    wallet_id uuid NOT NULL REFERENCES wallets (wallet_id) ON DELETE RESTRICT,
    kind varchar(16) NOT NULL,
    top_up_id uuid UNIQUE,
    payment_id uuid,
    hold_movement_id uuid,
    -- V6 uses this discriminator to reference an actual HOLD for the same payment.
    hold_movement_kind varchar(16) GENERATED ALWAYS AS
        (CASE WHEN hold_movement_id IS NOT NULL THEN 'HOLD'::varchar(16) END) STORED,
    occurred_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finalized boolean NOT NULL DEFAULT false,
    FOREIGN KEY (top_up_id, wallet_id, kind)
        REFERENCES top_ups (top_up_id, destination_wallet_id, kind) ON DELETE RESTRICT,
    CHECK ((kind IN ('CARD_TOP_UP', 'CASH_TOP_UP') AND top_up_id IS NOT NULL AND payment_id IS NULL)
        OR (kind IN ('HOLD', 'CAPTURE', 'RELEASE', 'COMMISSION') AND payment_id IS NOT NULL AND top_up_id IS NULL)),
    CHECK ((hold_movement_id IS NOT NULL) = (kind IN ('CAPTURE', 'RELEASE')))
);
CREATE INDEX financial_movements_wallet_time_idx ON financial_movements (wallet_id, occurred_at);

CREATE TABLE ledger_entries (
    movement_id uuid NOT NULL REFERENCES financial_movements (movement_id) ON DELETE RESTRICT,
    line_no integer NOT NULL CHECK (line_no > 0),
    ledger_account_id uuid NOT NULL REFERENCES ledger_accounts (ledger_account_id) ON DELETE RESTRICT,
    signed_amount numeric(18,2) NOT NULL CHECK (signed_amount <> 0 AND signed_amount <> 'NaN'::numeric),
    PRIMARY KEY (movement_id, line_no)
);
CREATE INDEX ledger_entries_account_idx ON ledger_entries (ledger_account_id);

-- Statement-level protection also covers TRUNCATE.
CREATE FUNCTION paylink_reject_history_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is immutable for %', TG_TABLE_NAME, TG_OP USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER wallets_immutable_identity
    BEFORE UPDATE ON wallets
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE FUNCTION paylink_reject_top_up_material_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.top_up_id, OLD.destination_wallet_id, OLD.source_agent_wallet_id, OLD.kind,
           OLD.merchant_reference, OLD.transfer_key, OLD.amount, OLD.created_at)
       IS DISTINCT FROM
       ROW(NEW.top_up_id, NEW.destination_wallet_id, NEW.source_agent_wallet_id, NEW.kind,
           NEW.merchant_reference, NEW.transfer_key, NEW.amount, NEW.created_at) THEN
        RAISE EXCEPTION 'top-up material identity is immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER top_ups_immutable_material
    BEFORE UPDATE ON top_ups
    FOR EACH ROW EXECUTE FUNCTION paylink_reject_top_up_material_change();
CREATE TRIGGER top_ups_preserve_history
    BEFORE DELETE OR TRUNCATE ON top_ups
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE TRIGGER ledger_accounts_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
CREATE TRIGGER financial_movements_preserve_history
    BEFORE DELETE OR TRUNCATE ON financial_movements
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
CREATE TRIGGER ledger_entries_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();

CREATE FUNCTION paylink_guard_movement_finalization() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.finalized IS DISTINCT FROM false THEN
            RAISE EXCEPTION 'new movement must start unfinalized' USING ERRCODE = '55000';
        END IF;
        RETURN NEW;
    END IF;

    -- The generated hold kind is derived from hold_movement_id after this BEFORE trigger.
    IF OLD.finalized OR NEW.finalized IS DISTINCT FROM true OR
       ROW(OLD.movement_id, OLD.operation_key, OLD.wallet_id, OLD.kind,
           OLD.top_up_id, OLD.payment_id, OLD.hold_movement_id, OLD.occurred_at)
       IS DISTINCT FROM
       ROW(NEW.movement_id, NEW.operation_key, NEW.wallet_id, NEW.kind,
           NEW.top_up_id, NEW.payment_id, NEW.hold_movement_id, NEW.occurred_at) THEN
        RAISE EXCEPTION 'movement may only be finalized once without material changes' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER financial_movements_guard_finalization
    BEFORE INSERT OR UPDATE ON financial_movements
    FOR EACH ROW EXECUTE FUNCTION paylink_guard_movement_finalization();

CREATE FUNCTION paylink_guard_ledger_entry_insert() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    parent_finalized boolean;
BEGIN
    -- Conflicts with the parent's finalization UPDATE and holds the lock until transaction end.
    SELECT finalized INTO parent_finalized
    FROM financial_movements WHERE movement_id = NEW.movement_id
    FOR NO KEY UPDATE;
    IF NOT FOUND THEN
        -- Do not let the later FK check substitute for locking a visible parent.
        RAISE EXCEPTION 'ledger entry requires a visible parent movement' USING ERRCODE = '23503';
    END IF;
    IF parent_finalized THEN
        RAISE EXCEPTION 'cannot append ledger entries to a finalized movement' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_entries_guard_insert
    BEFORE INSERT ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION paylink_guard_ledger_entry_insert();

CREATE FUNCTION paylink_validate_committed_movement() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    actual_finalized boolean;
    entry_count bigint;
    signed_sum numeric;
BEGIN
    -- NEW carries the original INSERT snapshot. Re-read the parent and its final line set.
    SELECT movement.finalized, count(entry.movement_id), coalesce(sum(entry.signed_amount), 0)
    INTO actual_finalized, entry_count, signed_sum
    FROM financial_movements movement
    LEFT JOIN ledger_entries entry ON entry.movement_id = movement.movement_id
    WHERE movement.movement_id = NEW.movement_id
    GROUP BY movement.finalized;

    IF actual_finalized IS DISTINCT FROM true THEN
        RAISE EXCEPTION 'movement % must be finalized before commit', NEW.movement_id USING ERRCODE = '23514';
    END IF;
    IF entry_count < 2 THEN
        RAISE EXCEPTION 'movement % requires at least two ledger entries', NEW.movement_id USING ERRCODE = '23514';
    END IF;
    IF signed_sum <> 0 THEN
        RAISE EXCEPTION 'movement % ledger entries must sum to zero', NEW.movement_id USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

-- Every new movement is checked once. Its lines cannot change after it passes the seal.
CREATE CONSTRAINT TRIGGER financial_movements_verify_posting
    AFTER INSERT ON financial_movements
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION paylink_validate_committed_movement();
