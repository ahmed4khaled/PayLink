-- Catalog and Fees (Basmala). Provider protocol, endpoints and credentials live outside this schema.
CREATE TABLE billers (
    biller_id uuid PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE CHECK (code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    display_name text NOT NULL CHECK (btrim(display_name) <> ''),
    active boolean NOT NULL DEFAULT true
);

CREATE TABLE biller_services (
    service_id uuid PRIMARY KEY,
    biller_id uuid NOT NULL REFERENCES billers (biller_id) ON DELETE RESTRICT,
    provider_service_code varchar(64) NOT NULL CHECK (provider_service_code ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    display_name text NOT NULL CHECK (btrim(display_name) <> ''),
    active boolean NOT NULL DEFAULT true,
    minimum_amount numeric(18,2) CHECK (minimum_amount > 0 AND minimum_amount <> 'NaN'::numeric),
    maximum_amount numeric(18,2) CHECK (maximum_amount > 0 AND maximum_amount <> 'NaN'::numeric),
    CHECK (minimum_amount <= maximum_amount),
    UNIQUE (biller_id, provider_service_code),
    UNIQUE (service_id, biller_id)
);

CREATE TABLE service_input_fields (
    service_id uuid NOT NULL REFERENCES biller_services (service_id) ON DELETE RESTRICT,
    field_name varchar(64) NOT NULL CHECK (field_name ~ '^[A-Za-z0-9][A-Za-z0-9._:-]*$'),
    required boolean NOT NULL,
    max_length smallint NOT NULL CHECK (max_length BETWEEN 1 AND 128),
    PRIMARY KEY (service_id, field_name)
);

CREATE TABLE fee_rules (
    fee_rule_id uuid PRIMARY KEY,
    service_id uuid NOT NULL REFERENCES biller_services (service_id) ON DELETE RESTRICT,
    kind varchar(12) NOT NULL,
    fixed_fee numeric(18,2) CHECK (fixed_fee >= 0 AND fixed_fee <> 'NaN'::numeric),
    percentage_rate numeric(12,8) CHECK (percentage_rate >= 0 AND percentage_rate <> 'NaN'::numeric),
    minimum_fee numeric(18,2) CHECK (minimum_fee >= 0 AND minimum_fee <> 'NaN'::numeric),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (fee_rule_id, kind),
    CHECK ((kind = 'FIXED' AND fixed_fee IS NOT NULL AND percentage_rate IS NULL AND minimum_fee IS NULL)
        OR (kind = 'PERCENTAGE' AND fixed_fee IS NULL AND percentage_rate IS NOT NULL AND minimum_fee IS NOT NULL)
        OR (kind = 'TIERED' AND fixed_fee IS NULL AND percentage_rate IS NULL AND minimum_fee IS NULL))
);
CREATE INDEX fee_rules_service_idx ON fee_rules (service_id);
CREATE UNIQUE INDEX fee_rules_active_service_uk ON fee_rules (service_id) WHERE active;

CREATE TABLE fee_tiers (
    fee_tier_id uuid PRIMARY KEY,
    fee_rule_id uuid NOT NULL,
    rule_kind varchar(12) GENERATED ALWAYS AS ('TIERED'::varchar(12)) STORED,
    upper_bound numeric(18,2) CHECK (upper_bound > 0 AND upper_bound <> 'NaN'::numeric),
    fee numeric(18,2) NOT NULL CHECK (fee >= 0 AND fee <> 'NaN'::numeric),
    FOREIGN KEY (fee_rule_id, rule_kind) REFERENCES fee_rules (fee_rule_id, kind) ON DELETE RESTRICT,
    UNIQUE NULLS NOT DISTINCT (fee_rule_id, upper_bound)
);

-- Promotions represent the brief's zero-fee rule. Endpoint semantics and overlap policy stay open.
CREATE TABLE promotions (
    promotion_id uuid PRIMARY KEY,
    biller_id uuid NOT NULL REFERENCES billers (biller_id) ON DELETE RESTRICT,
    starts_on date NOT NULL,
    ends_on date NOT NULL CHECK (ends_on >= starts_on),
    active boolean NOT NULL DEFAULT true
);
CREATE INDEX promotions_biller_dates_idx ON promotions (biller_id, starts_on, ends_on);
