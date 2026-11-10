-- Strategy PnL time series; populated by StrategyPnlSnapshotService.
CREATE TABLE IF NOT EXISTS strategy_pnl_snapshot (
    strategy_id     TEXT NOT NULL REFERENCES strategies(id) ON DELETE CASCADE,
    as_of           TIMESTAMPTZ NOT NULL,
    cash_flow       NUMERIC(20,6) NOT NULL DEFAULT 0,
    market_value    NUMERIC(20,6) NOT NULL DEFAULT 0,
    fees            NUMERIC(20,6) NOT NULL DEFAULT 0,
    pnl             NUMERIC(20,6) NOT NULL DEFAULT 0,
    source          TEXT NOT NULL DEFAULT 'STRATEGY_LEDGER',
    positions_json  JSONB NOT NULL DEFAULT '[]'::jsonb,
    PRIMARY KEY (strategy_id, as_of)
);
CREATE INDEX IF NOT EXISTS idx_strategy_pnl_snapshot_time
    ON strategy_pnl_snapshot (strategy_id, as_of DESC);
