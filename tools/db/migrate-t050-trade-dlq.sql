-- P0-01: never drop a fill. Trades that cannot be attributed (missing order row,
-- unknown account/venue, or exhausted retries) land here instead of being lost.
CREATE TABLE IF NOT EXISTS trade_dlq (
    dlq_id           BIGSERIAL PRIMARY KEY,
    trade_id         TEXT NOT NULL,
    client_order_id  BIGINT,
    account_id       TEXT NOT NULL DEFAULT '',
    instrument_id    TEXT NOT NULL DEFAULT '',
    side             TEXT NOT NULL DEFAULT '',
    price            NUMERIC(20,6) NOT NULL DEFAULT 0,
    qty              INTEGER NOT NULL DEFAULT 0,
    request_id       TEXT NOT NULL DEFAULT '',
    reason           TEXT NOT NULL DEFAULT '',
    attempts         INTEGER NOT NULL DEFAULT 0,
    status           TEXT NOT NULL DEFAULT 'OPEN',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_id, reason)
);

CREATE INDEX IF NOT EXISTS idx_trade_dlq_status ON trade_dlq(status, created_at);
