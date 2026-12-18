CREATE TABLE payment_limit_configuration (
    configuration_id smallint PRIMARY KEY CHECK (configuration_id = 1),
    version bigint NOT NULL CHECK (version >= 1),
    basic_daily_limit numeric(18, 2) NOT NULL CHECK (basic_daily_limit > 0),
    verified_daily_limit numeric(18, 2) NOT NULL CHECK (verified_daily_limit > 0),
    single_minimum numeric(18, 2) NOT NULL CHECK (single_minimum > 0),
    single_maximum numeric(18, 2) NOT NULL CHECK (single_maximum > 0),
    updated_at timestamptz NOT NULL,
    CHECK (single_minimum <= single_maximum)
);

INSERT INTO payment_limit_configuration (
    configuration_id, version, basic_daily_limit, verified_daily_limit,
    single_minimum, single_maximum, updated_at)
VALUES (1, 1, 5000.00, 30000.00, 5.00, 10000.00, CURRENT_TIMESTAMP);
