-- T036: strategy-owned position ledger for closeout, PnL and emergency flatten.
BEGIN;
CREATE TABLE IF NOT EXISTS strategy_positions (
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    instrument_id   TEXT NOT NULL REFERENCES instruments(id),
    today_long      INTEGER NOT NULL DEFAULT 0,
    today_short     INTEGER NOT NULL DEFAULT 0,
    yesterday_long  INTEGER NOT NULL DEFAULT 0,
    yesterday_short INTEGER NOT NULL DEFAULT 0,
    long_qty        INTEGER NOT NULL DEFAULT 0,
    short_qty       INTEGER NOT NULL DEFAULT 0,
    avg_price       NUMERIC(20, 6) NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (strategy_id, account_id, instrument_id)
);
CREATE INDEX IF NOT EXISTS idx_strategy_positions_strategy
    ON strategy_positions(strategy_id, instrument_id);
COMMIT;
