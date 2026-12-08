-- T-062 volatility desk (carry_vol) schema.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- Management plane boundary: every table here is written by the control plane
-- as storage (runner snapshots, trader drafts, raw IV samples) or by the
-- scheduled band task. Nothing in a request handler derives market values.

BEGIN;

-- Latest runner-published snapshot per carry strategy. JSON is produced by
-- CarryVolRunner; the control plane never edits it.
CREATE TABLE IF NOT EXISTS carry_strategy_state (
    strategy_id     TEXT PRIMARY KEY REFERENCES strategies(id),
    ors_id          TEXT,
    version         TEXT NOT NULL DEFAULT '',
    state_json      JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Trader drafts per strategy and expiry. A draft is not effective until it is
-- published into a new strategy version.
CREATE TABLE IF NOT EXISTS carry_param_drafts (
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    expiry          INTEGER NOT NULL,
    draft_json      JSONB NOT NULL DEFAULT '{}'::jsonb,
    draft_hash      TEXT NOT NULL DEFAULT '',
    updated_by      TEXT NOT NULL DEFAULT '',
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (strategy_id, expiry)
);

-- Raw intraday IV observations, accumulated once a minute per trading day.
-- Input of the scheduled band task only.
CREATE TABLE IF NOT EXISTS carry_iv_samples (
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    expiry          INTEGER NOT NULL,
    trade_date      DATE NOT NULL,
    product         TEXT NOT NULL DEFAULT '',
    atm_vol_sum     DOUBLE PRECISION NOT NULL DEFAULT 0,
    atm_vol_min     DOUBLE PRECISION NOT NULL DEFAULT 0,
    atm_vol_max     DOUBLE PRECISION NOT NULL DEFAULT 0,
    skew_sum        DOUBLE PRECISION NOT NULL DEFAULT 0,
    sample_count    INTEGER NOT NULL DEFAULT 0,
    last_sample_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (strategy_id, expiry, trade_date)
);

-- Output of CarryBandTask: band width per product and expiry.
CREATE TABLE IF NOT EXISTS carry_vol_bands (
    product                 TEXT NOT NULL,
    expiry                  INTEGER NOT NULL,
    as_of                   DATE NOT NULL,
    half_width_vol_pt       DOUBLE PRECISION NOT NULL,
    wing_half_width_vol_pt  DOUBLE PRECISION NOT NULL,
    low_vol                 DOUBLE PRECISION NOT NULL,
    high_vol                DOUBLE PRECISION NOT NULL,
    sample_days             INTEGER NOT NULL,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (product, expiry)
);

COMMIT;
