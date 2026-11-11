-- W2-04: the runtime computes limit/used/remaining/utilization from its risk
-- snapshot and reports it; the management plane only stores and displays it.
CREATE TABLE IF NOT EXISTS runtime_risk_reports (
    strategy_id         TEXT PRIMARY KEY REFERENCES strategies(id) ON DELETE CASCADE,
    account_id          TEXT NOT NULL,
    as_of               TIMESTAMPTZ NOT NULL,
    max_open_orders     INTEGER NOT NULL DEFAULT 0,
    used_open_orders    INTEGER NOT NULL DEFAULT 0,
    max_traded_qty      BIGINT NOT NULL DEFAULT 0,
    used_traded_qty     BIGINT NOT NULL DEFAULT 0,
    max_gross_position  INTEGER NOT NULL DEFAULT 0,
    used_gross_position INTEGER NOT NULL DEFAULT 0,
    max_notional        NUMERIC(20, 4) NOT NULL DEFAULT 0,
    used_notional       NUMERIC(20, 4) NOT NULL DEFAULT 0,
    remaining_open_orders     INTEGER NOT NULL DEFAULT 0,
    remaining_traded_qty      BIGINT NOT NULL DEFAULT 0,
    remaining_gross_position  INTEGER NOT NULL DEFAULT 0,
    remaining_notional        NUMERIC(20, 4) NOT NULL DEFAULT 0,
    utilization         DOUBLE PRECISION,
    source              TEXT NOT NULL DEFAULT 'RUNTIME',
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_runtime_risk_reports_account
    ON runtime_risk_reports (account_id, as_of DESC);

-- The migration runs as postgres; the control plane connects as quantlink.
GRANT SELECT, INSERT, UPDATE, DELETE ON runtime_risk_reports TO quantlink;
