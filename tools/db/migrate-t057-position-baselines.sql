-- T057: immutable close snapshots + baseline for incremental reconciliation.
--
-- The management plane must not reconstruct overnight positions from the
-- complete local trade history. At each close it stores the authoritative
-- account position snapshot and the strategy daily state, then reconciles only
-- trades that happened after the snapshot cutoff.
CREATE TABLE IF NOT EXISTS position_snapshot_run (
    run_id              UUID PRIMARY KEY,
    trading_day         DATE NOT NULL,
    session_type        TEXT NOT NULL CHECK (session_type IN ('DAY', 'NIGHT')),
    run_key             TEXT NOT NULL,
    status              TEXT NOT NULL,
    cutoff_at           TIMESTAMPTZ,
    started_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at        TIMESTAMPTZ,
    source              TEXT NOT NULL,
    issue_count         INTEGER NOT NULL DEFAULT 0,
    issues_json         JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trading_day, session_type, run_key)
);

CREATE TABLE IF NOT EXISTS position_snapshot (
    snapshot_id          UUID PRIMARY KEY,
    run_id               UUID NOT NULL REFERENCES position_snapshot_run(run_id),
    scope_type           TEXT NOT NULL CHECK (
                             scope_type IN ('ACCOUNT', 'STRATEGY', 'MANUAL', 'UNASSIGNED')
                         ),
    scope_id             TEXT NOT NULL,
    account_id           TEXT,
    strategy_version     TEXT,
    deployment_id        BIGINT,
    deployment_generation BIGINT,
    config_hash          TEXT,
    source               TEXT NOT NULL,
    as_of                TIMESTAMPTZ NOT NULL,
    source_observed_at   TIMESTAMPTZ,
    captured_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    total_long           INTEGER NOT NULL DEFAULT 0,
    total_short          INTEGER NOT NULL DEFAULT 0,
    status               TEXT NOT NULL,
    UNIQUE (run_id, scope_type, scope_id)
);

CREATE TABLE IF NOT EXISTS position_snapshot_item (
    snapshot_id          UUID NOT NULL REFERENCES position_snapshot(snapshot_id),
    instrument_id        TEXT NOT NULL,
    exchange             TEXT NOT NULL DEFAULT '',
    today_long           INTEGER NOT NULL DEFAULT 0,
    today_short          INTEGER NOT NULL DEFAULT 0,
    yesterday_long       INTEGER NOT NULL DEFAULT 0,
    yesterday_short      INTEGER NOT NULL DEFAULT 0,
    long_qty             INTEGER NOT NULL DEFAULT 0,
    short_qty            INTEGER NOT NULL DEFAULT 0,
    avg_price            NUMERIC(20, 6) NOT NULL DEFAULT 0,
    PRIMARY KEY (snapshot_id, instrument_id, exchange)
);

CREATE TABLE IF NOT EXISTS strategy_daily_init_snapshot (
    snapshot_id          UUID PRIMARY KEY,
    run_id               UUID NOT NULL REFERENCES position_snapshot_run(run_id),
    strategy_id          TEXT NOT NULL,
    strategy_version     TEXT NOT NULL,
    deployment_id        BIGINT,
    deployment_generation BIGINT,
    config_hash          TEXT,
    trading_day          DATE NOT NULL,
    session_type         TEXT NOT NULL,
    avg_px               NUMERIC(20, 6),
    ytd1                 INTEGER,
    today1               INTEGER,
    ytd2                 INTEGER,
    px1                  NUMERIC(20, 6),
    px2                  NUMERIC(20, 6),
    max_pnl              NUMERIC(20, 6),
    pnl                  NUMERIC(20, 6),
    strategy_saved_at    TIMESTAMPTZ,
    source               TEXT NOT NULL,
    as_of                TIMESTAMPTZ NOT NULL,
    captured_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (run_id, strategy_id, strategy_version, deployment_id)
);

CREATE TABLE IF NOT EXISTS position_baselines (
    baseline_id          UUID PRIMARY KEY,
    scope_type           TEXT NOT NULL CHECK (scope_type IN ('ACCOUNT', 'STRATEGY')),
    scope_id             TEXT NOT NULL,
    instrument_id        TEXT NOT NULL,
    snapshot_id          UUID NOT NULL REFERENCES position_snapshot(snapshot_id),
    as_of                TIMESTAMPTZ NOT NULL,
    effective_from       TIMESTAMPTZ NOT NULL,
    effective_until      TIMESTAMPTZ,
    source               TEXT NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_position_snapshot_run_day
    ON position_snapshot_run (trading_day, session_type, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_position_snapshot_scope
    ON position_snapshot (scope_type, scope_id, as_of DESC);
CREATE INDEX IF NOT EXISTS idx_position_baseline_scope
    ON position_baselines (scope_type, scope_id, instrument_id, effective_from DESC);
