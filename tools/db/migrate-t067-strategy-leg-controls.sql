-- T-067 per-contract (sub-strategy) controls of a strategy and their history.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- docs/architecture/33-子策略控制与中枢服务.md §3. A trader stops, restricts or
-- resizes one option contract of a running strategy without touching the
-- strategy version. Every change is one revision of the strategy's controls:
-- the current row per contract, plus one history row per contract per revision
-- that is never updated except for the strategy's receipt (received, applied
-- or rejected).
--
-- Management plane boundary: the control plane validates and stores what the
-- trader entered and the receipts the strategy reports. It derives nothing:
-- positions, excess and block reasons come from the strategy as they are.

BEGIN;

-- One row per strategy: the revision counter and the strategy's last receipt.
CREATE TABLE IF NOT EXISTS strategy_leg_control_state (
    strategy_id       TEXT PRIMARY KEY REFERENCES strategies(id),
    -- the latest revision written; every change takes the next one
    revision          BIGINT NOT NULL DEFAULT 0,
    -- the latest revision the strategy has fetched, and the latest it applied
    fetched_revision  BIGINT NOT NULL DEFAULT 0,
    applied_revision  BIGINT NOT NULL DEFAULT 0,
    ors_id            TEXT,
    chains            TEXT[] NOT NULL DEFAULT '{}',
    -- the strategy's per-contract status as it reported it (mode, position, excess, block)
    legs              JSONB NOT NULL DEFAULT '[]'::jsonb,
    reported_at       TIMESTAMPTZ
);

-- The controls in force: what the strategy fetches.
CREATE TABLE IF NOT EXISTS strategy_leg_controls (
    strategy_id    TEXT NOT NULL REFERENCES strategies(id),
    instrument_id  TEXT NOT NULL,
    mode           TEXT NOT NULL CHECK (mode IN ('ACTIVE', 'CLOSE_ONLY', 'HALT', 'FLATTEN')),
    -- null: the strategy version's maxLotsPerContract / lotQty
    max_lots       INTEGER CHECK (max_lots >= 0),
    lot_qty        INTEGER CHECK (lot_qty >= 1),
    theta_mult     DOUBLE PRECISION NOT NULL DEFAULT 1 CHECK (theta_mult > 0 AND theta_mult <= 10),
    revision       BIGINT NOT NULL,
    reason         TEXT NOT NULL,
    operator       TEXT NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (strategy_id, instrument_id)
);

-- Every change, never deleted: before and after, who, why, and the receipt.
CREATE TABLE IF NOT EXISTS strategy_leg_control_history (
    id               BIGSERIAL PRIMARY KEY,
    strategy_id      TEXT NOT NULL REFERENCES strategies(id),
    revision         BIGINT NOT NULL,
    instrument_id    TEXT NOT NULL,
    before_value     JSONB,
    after_value      JSONB NOT NULL,
    reason           TEXT NOT NULL,
    operator         TEXT NOT NULL,
    request_id       TEXT NOT NULL DEFAULT '',
    submitted_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    received_at      TIMESTAMPTZ,
    applied_at       TIMESTAMPTZ,
    rejected_reason  TEXT,
    -- set once the ack monitor raised the timeout alert
    timeout_at       TIMESTAMPTZ,
    UNIQUE (strategy_id, revision, instrument_id)
);

CREATE INDEX IF NOT EXISTS strategy_leg_control_history_open
    ON strategy_leg_control_history (submitted_at)
    WHERE applied_at IS NULL AND rejected_reason IS NULL AND timeout_at IS NULL;

COMMIT;
