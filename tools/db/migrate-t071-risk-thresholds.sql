-- T-071 risk thresholds: configurable per-window order/cancel/duplicate/trade count limits,
-- evaluated by RiskThresholdService into system_alerts + WS events when count >= threshold.
-- Shadow DB migration. Safe to re-run. Review before production.

BEGIN;

CREATE TABLE IF NOT EXISTS risk_thresholds (
    metric          TEXT PRIMARY KEY
                    CHECK (metric IN ('ORDER_COUNT', 'CANCEL_COUNT', 'DUPLICATE_ORDER_COUNT', 'TRADE_COUNT')),
    threshold       INTEGER NOT NULL CHECK (threshold >= 0),
    window_seconds  INTEGER NOT NULL CHECK (window_seconds > 0),
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    severity        TEXT NOT NULL DEFAULT 'P1',
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO risk_thresholds (metric, threshold, window_seconds, enabled, severity) VALUES
    ('ORDER_COUNT', 100, 60, TRUE, 'P1'),
    ('CANCEL_COUNT', 20, 60, TRUE, 'P1'),
    ('DUPLICATE_ORDER_COUNT', 10, 60, TRUE, 'P1'),
    ('TRADE_COUNT', 50, 60, TRUE, 'P1')
ON CONFLICT (metric) DO NOTHING;

CREATE TABLE IF NOT EXISTS risk_metric_events (
    id              BIGSERIAL PRIMARY KEY,
    metric          TEXT NOT NULL,
    strategy_id     TEXT,
    instrument_id   TEXT,
    side            TEXT,
    price           NUMERIC(20, 6),
    client_order_id BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_risk_metric_events_metric_time
    ON risk_metric_events (metric, created_at);

-- Order status updates now stamp updated_at; backfill historical cancels with their
-- creation time so CANCEL_COUNT windows include orders cancelled before t071.
UPDATE orders SET updated_at = created_at
WHERE status = 'CANCELED' AND updated_at IS NULL;

COMMIT;
