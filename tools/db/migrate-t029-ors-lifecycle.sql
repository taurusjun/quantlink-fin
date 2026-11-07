-- T-029: ORS is a child of RuntimeAgent, not an independently activated object.
-- One account = one agent = one ORS. ORS status is process status.
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS pid BIGINT NOT NULL DEFAULT 0;
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ;
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS error TEXT NOT NULL DEFAULT '';

UPDATE ors_instances
SET status = CASE
    WHEN status IN ('ACTIVE', 'STARTING', 'RUNNING') THEN 'RUNNING'
    ELSE 'STOPPED'
END,
updated_at = now();

DROP INDEX IF EXISTS uq_account_single_active_ors;
DROP INDEX IF EXISTS uq_agent_single_active_ors;
CREATE UNIQUE INDEX IF NOT EXISTS uq_account_single_ors ON ors_instances(account_id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_single_ors ON ors_instances(agent_id);


-- Strategy deployment: one placement per strategy/account. Status is
-- INACTIVE (deployed, process stopped) or ACTIVE (process running).
DELETE FROM strategy_deployments a
USING strategy_deployments b
WHERE a.strategy_id = b.strategy_id
  AND a.account_id = b.account_id
  AND a.deployment_id < b.deployment_id;

UPDATE strategy_deployments
SET status = CASE
        WHEN status = 'ACTIVE' THEN 'ACTIVE'
        WHEN status = 'FAILED' THEN 'FAILED'
        ELSE 'INACTIVE'
    END,
    actual_state = CASE
        WHEN status = 'ACTIVE' THEN COALESCE(NULLIF(actual_state, 'UNKNOWN'), 'STOPPED')
        ELSE 'STOPPED'
    END,
    updated_at = now();

DROP INDEX IF EXISTS uq_active_deployment_per_strategy_account;
CREATE UNIQUE INDEX IF NOT EXISTS uq_deployment_per_strategy_account
ON strategy_deployments(strategy_id, account_id);

CREATE TABLE IF NOT EXISTS strategy_alerts (
    alert_id        BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    ors_id          TEXT REFERENCES ors_instances(ors_id),
    account_id      TEXT REFERENCES accounts(id),
    instrument_id   TEXT NOT NULL,
    side            TEXT NOT NULL,
    price           DOUBLE PRECISION NOT NULL DEFAULT 0,
    qty             INTEGER NOT NULL DEFAULT 0,
    reason          TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'NEW',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    acked_at        TIMESTAMPTZ,
    acked_by        TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_strategy_alerts_status
ON strategy_alerts(status, created_at DESC);

CREATE TABLE IF NOT EXISTS pair_state (
    strategy_id     TEXT PRIMARY KEY REFERENCES strategies(id),
    ors_id          TEXT REFERENCES ors_instances(ors_id),
    state_json      JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
