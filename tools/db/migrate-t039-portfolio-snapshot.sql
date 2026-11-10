-- Independent portfolio aggregate produced by a scheduled data task.
CREATE TABLE IF NOT EXISTS portfolio_snapshot (
    as_of            TIMESTAMPTZ PRIMARY KEY,
    equity           NUMERIC(20,6) NOT NULL DEFAULT 0,
    available        NUMERIC(20,6) NOT NULL DEFAULT 0,
    margin           NUMERIC(20,6) NOT NULL DEFAULT 0,
    account_count    INTEGER NOT NULL DEFAULT 0,
    snapshot_count   INTEGER NOT NULL DEFAULT 0,
    source           TEXT NOT NULL DEFAULT 'PARTIAL',
    accounts_json    JSONB NOT NULL DEFAULT '[]'::jsonb
);
