-- Wallet needs immutable hold material to capture or release without reading Payment-owned storage.
ALTER TABLE financial_movements
    ADD COLUMN biller_code varchar(64),
    ADD COLUMN principal_amount numeric(18,2),
    ADD COLUMN fee_amount numeric(18,2);

ALTER TABLE financial_movements DISABLE TRIGGER financial_movements_guard_finalization;

UPDATE financial_movements movement
SET biller_code = quote.biller_code,
    principal_amount = quote.principal,
    fee_amount = quote.fee
FROM payments payment
JOIN payment_quotes quote ON quote.quote_id = payment.quote_id
WHERE movement.payment_id = payment.payment_id AND movement.kind = 'HOLD';

ALTER TABLE financial_movements ENABLE TRIGGER financial_movements_guard_finalization;

ALTER TABLE financial_movements
    ADD CONSTRAINT financial_movements_hold_material_check CHECK (
        (kind = 'HOLD' AND biller_code IS NOT NULL
            AND biller_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'
            AND principal_amount IS NOT NULL AND fee_amount IS NOT NULL
            AND principal_amount > 0 AND principal_amount <> 'NaN'::numeric
            AND fee_amount >= 0 AND fee_amount <> 'NaN'::numeric
            AND principal_amount + fee_amount > 0)
        OR (kind <> 'HOLD' AND biller_code IS NULL
            AND principal_amount IS NULL AND fee_amount IS NULL)
    );

INSERT INTO ledger_accounts (ledger_account_id, wallet_id, kind, system_code)
VALUES ('00000000-0000-0000-0000-000000000002', NULL, 'FEE_INCOME', 'FEE_INCOME');

CREATE OR REPLACE FUNCTION paylink_guard_movement_finalization() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.finalized IS DISTINCT FROM false THEN
            RAISE EXCEPTION 'new movement must start unfinalized' USING ERRCODE = '55000';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.finalized OR NEW.finalized IS DISTINCT FROM true OR
       ROW(OLD.movement_id, OLD.operation_key, OLD.wallet_id, OLD.kind,
           OLD.top_up_id, OLD.payment_id, OLD.hold_movement_id, OLD.occurred_at,
           OLD.biller_code, OLD.principal_amount, OLD.fee_amount)
       IS DISTINCT FROM
       ROW(NEW.movement_id, NEW.operation_key, NEW.wallet_id, NEW.kind,
           NEW.top_up_id, NEW.payment_id, NEW.hold_movement_id, NEW.occurred_at,
           NEW.biller_code, NEW.principal_amount, NEW.fee_amount) THEN
        RAISE EXCEPTION 'movement may only be finalized once without material changes' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
