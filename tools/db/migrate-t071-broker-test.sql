-- T-071 broker acceptance test: per-window order/cancel/duplicate/trade count rules and the
-- warnings they gave, kept apart from system_alerts. Used only when QF_BROKER_TEST_ACCOUNT is set
-- (docs/runbooks/broker-test.md). Safe to re-run.

BEGIN;

-- The first version of t071 kept these beside the daily monitoring.
DROP TABLE IF EXISTS risk_thresholds, risk_metric_events;
DELETE FROM system_alerts WHERE name LIKE 'risk-threshold-%';

CREATE TABLE IF NOT EXISTS broker_test_rules (
    metric          TEXT PRIMARY KEY
                    CHECK (metric IN ('ORDER_COUNT', 'CANCEL_COUNT', 'DUPLICATE_ORDER_COUNT', 'TRADE_COUNT')),
    threshold       INTEGER NOT NULL CHECK (threshold > 0),
    window_seconds  INTEGER NOT NULL CHECK (window_seconds > 0),
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO broker_test_rules (metric, threshold, window_seconds) VALUES
    ('ORDER_COUNT', 100, 60),
    ('CANCEL_COUNT', 20, 60),
    ('DUPLICATE_ORDER_COUNT', 10, 60),
    ('TRADE_COUNT', 50, 60)
ON CONFLICT (metric) DO NOTHING;

CREATE TABLE IF NOT EXISTS broker_test_alerts (
    id              BIGSERIAL PRIMARY KEY,
    account_id      TEXT NOT NULL,
    metric          TEXT NOT NULL,
    threshold       INTEGER NOT NULL,
    window_seconds  INTEGER NOT NULL,
    fired_count     INTEGER NOT NULL,
    peak_count      INTEGER NOT NULL,
    fired_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at     TIMESTAMPTZ
);

-- One open warning per rule and account.
CREATE UNIQUE INDEX IF NOT EXISTS uq_broker_test_alerts_open
    ON broker_test_alerts (account_id, metric) WHERE resolved_at IS NULL;

CREATE TABLE IF NOT EXISTS broker_test_duplicate_orders (
    id              BIGSERIAL PRIMARY KEY,
    account_id      TEXT NOT NULL,
    strategy_id     TEXT,
    instrument_id   TEXT,
    side            TEXT,
    price           NUMERIC(20, 6),
    client_order_id BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_broker_test_duplicates_time
    ON broker_test_duplicate_orders (account_id, created_at);

COMMIT;
