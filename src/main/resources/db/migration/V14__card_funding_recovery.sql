-- Persist card funding intent before provider I/O and bind provider evidence to the eventual posting.
ALTER TABLE top_ups ADD COLUMN idempotency_key varchar(128);
ALTER TABLE top_ups ADD COLUMN card_reference_fingerprint varchar(64);
ALTER TABLE top_ups ADD COLUMN provider_transaction_reference varchar(128);
ALTER TABLE top_ups ADD CONSTRAINT top_ups_card_idempotency_material_ck CHECK (
    (idempotency_key IS NULL AND card_reference_fingerprint IS NULL)
    OR (kind = 'CARD_TOP_UP' AND idempotency_key IS NOT NULL
        AND card_reference_fingerprint ~ '^[0-9a-f]{64}$')
);

CREATE UNIQUE INDEX top_ups_card_idempotency_uk
    ON top_ups (destination_wallet_id, idempotency_key)
    WHERE kind = 'CARD_TOP_UP' AND idempotency_key IS NOT NULL;
CREATE UNIQUE INDEX top_ups_provider_transaction_reference_uk
    ON top_ups (provider_transaction_reference)
    WHERE provider_transaction_reference IS NOT NULL;

CREATE OR REPLACE FUNCTION paylink_reject_top_up_material_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(OLD.top_up_id, OLD.destination_wallet_id, OLD.source_agent_wallet_id, OLD.kind,
           OLD.merchant_reference, OLD.idempotency_key, OLD.card_reference_fingerprint,
           OLD.transfer_key, OLD.amount, OLD.created_at)
       IS DISTINCT FROM
       ROW(NEW.top_up_id, NEW.destination_wallet_id, NEW.source_agent_wallet_id, NEW.kind,
           NEW.merchant_reference, NEW.idempotency_key, NEW.card_reference_fingerprint,
           NEW.transfer_key, NEW.amount, NEW.created_at) THEN
        RAISE EXCEPTION 'top-up material identity is immutable' USING ERRCODE = '55000';
    END IF;
    IF OLD.provider_transaction_reference IS NOT NULL
       AND NEW.provider_transaction_reference IS DISTINCT FROM OLD.provider_transaction_reference THEN
        RAISE EXCEPTION 'provider transaction reference is immutable once recorded' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
