-- T-047: per-date trading-session overrides.
-- Base session times live in instrument_trading_sessions; this table lets a
-- trader disable or adjust DAY/NIGHT trading for one instrument on one date.

BEGIN;

CREATE TABLE IF NOT EXISTS trading_session_overrides (
    instrument_id TEXT NOT NULL REFERENCES instruments(id),
    trade_date    DATE NOT NULL,
    session_type  TEXT NOT NULL CHECK (session_type IN ('DAY', 'NIGHT')),
    enabled       BOOLEAN NOT NULL DEFAULT TRUE,
    start_time    TIME,
    end_time      TIME,
    reason        TEXT NOT NULL DEFAULT '',
    updated_by    TEXT NOT NULL DEFAULT '',
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, trade_date, session_type)
);

CREATE INDEX IF NOT EXISTS idx_session_override_date
    ON trading_session_overrides (trade_date, session_type);

COMMIT;
