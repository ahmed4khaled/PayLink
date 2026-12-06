-- Wallet and Payment (Sama and Ahmed). Payment has no reverse FK to the ledger.
ALTER TABLE payments ADD CONSTRAINT payments_id_wallet_uk UNIQUE (payment_id, payer_wallet_id);
ALTER TABLE financial_movements
    ADD CONSTRAINT financial_movements_payment_wallet_fk
        FOREIGN KEY (payment_id, wallet_id) REFERENCES payments (payment_id, payer_wallet_id) ON DELETE RESTRICT,
    ADD CONSTRAINT financial_movements_identity_kind_uk UNIQUE (movement_id, payment_id, kind);
ALTER TABLE financial_movements
    ADD CONSTRAINT financial_movements_hold_fk
        FOREIGN KEY (hold_movement_id, payment_id, hold_movement_kind)
        REFERENCES financial_movements (movement_id, payment_id, kind) ON DELETE RESTRICT;

CREATE INDEX financial_movements_payment_idx ON financial_movements (payment_id, wallet_id)
    WHERE payment_id IS NOT NULL;
CREATE INDEX financial_movements_hold_idx ON financial_movements (hold_movement_id)
    WHERE hold_movement_id IS NOT NULL;
CREATE UNIQUE INDEX financial_movements_single_hold_or_commission_uk
    ON financial_movements (payment_id, kind) WHERE kind IN ('HOLD', 'COMMISSION');
CREATE UNIQUE INDEX financial_movements_single_disposition_uk
    ON financial_movements (payment_id) WHERE kind IN ('CAPTURE', 'RELEASE');

CREATE TABLE commission_awards (
    payment_id uuid PRIMARY KEY,
    agent_wallet_id uuid NOT NULL,
    movement_id uuid NOT NULL,
    movement_kind varchar(16) GENERATED ALWAYS AS ('COMMISSION'::varchar(16)) STORED,
    amount numeric(18,2) NOT NULL CHECK (amount > 0 AND amount <> 'NaN'::numeric),
    awarded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (payment_id, agent_wallet_id) REFERENCES payments (payment_id, payer_wallet_id) ON DELETE RESTRICT,
    FOREIGN KEY (movement_id, payment_id, movement_kind)
        REFERENCES financial_movements (movement_id, payment_id, kind) ON DELETE RESTRICT
);

CREATE TRIGGER commission_awards_append_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON commission_awards
    FOR EACH STATEMENT EXECUTE FUNCTION paylink_reject_history_mutation();
