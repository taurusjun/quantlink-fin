-- T-063 option quote panel schema.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- Management plane boundary: the panel's prices and implied vols are computed
-- by the runtime process (OptionPanelMain) and published here. The control
-- plane only stores the latest snapshot per chain and forwards it; no request
-- handler derives any value inside it.

BEGIN;

-- Latest chain snapshot published by the runtime. One row per product month.
CREATE TABLE IF NOT EXISTS option_panel_state (
    chain_id        TEXT PRIMARY KEY,
    underlying_id   TEXT NOT NULL,
    trading_day     INTEGER,
    expiry_date     DATE,
    version         BIGINT NOT NULL DEFAULT 0,
    published_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    received_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    snapshot        JSONB NOT NULL,
    contract_count  INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS option_panel_state_received_at
    ON option_panel_state (received_at DESC);

COMMIT;
