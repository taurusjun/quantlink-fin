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

CREATE TABLE IF NOT EXISTS strategy_daily_state (
    strategy_id     TEXT PRIMARY KEY REFERENCES strategies(id),
    trade_date      DATE NOT NULL,
    avg_px          DOUBLE PRECISION NOT NULL DEFAULT 0,
    ytd1            INTEGER NOT NULL DEFAULT 0,
    today1          INTEGER NOT NULL DEFAULT 0,
    ytd2            INTEGER NOT NULL DEFAULT 0,
    px1             DOUBLE PRECISION NOT NULL DEFAULT 0,
    px2             DOUBLE PRECISION NOT NULL DEFAULT 0,
    max_pnl         DOUBLE PRECISION NOT NULL DEFAULT 0,
    pnl             DOUBLE PRECISION NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS instrument_fees (
    account_id       TEXT NOT NULL REFERENCES accounts(id),
    instrument_id    TEXT NOT NULL REFERENCES instruments(id),
    exchange         TEXT NOT NULL DEFAULT '',
    fee_money_buy    DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_money_sell   DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_volume_buy   DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_volume_sell  DOUBLE PRECISION NOT NULL DEFAULT 0,
    multiplier       DOUBLE PRECISION NOT NULL DEFAULT 1,
    prev_settle      DOUBLE PRECISION NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id)
);

INSERT INTO instrument_fees (instrument_id, exchange, multiplier)
SELECT id, exchange, multiplier FROM instruments
ON CONFLICT (instrument_id) DO NOTHING;

UPDATE strategies
SET config_json = config_json || '{
  "priceRatio": 1,
  "tickSize": 1,
  "alpha": 0.0000240672,
  "avgSpreadAway": 100,
  "entrySpread": 5,
  "exitSpread": 2,
  "removeSpread": 3,
  "orderQty": 1,
  "maxPairPosition": 1,
  "slopTicks": 0.5,
  "cooldownMillis": 60000,
  "hedgeTimeoutMillis": 60000,
  "closeoutTime": "14:57"
}'::jsonb
WHERE id = 'TEST-STRAT-PAIR-01';

INSERT INTO strategy_daily_state (strategy_id, trade_date, avg_px)
VALUES ('TEST-STRAT-PAIR-01', CURRENT_DATE, 0)
ON CONFLICT (strategy_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS strategy_pair_configs (
    strategy_id            TEXT PRIMARY KEY REFERENCES strategies(id),
    leg1                   TEXT NOT NULL,
    leg2                   TEXT NOT NULL,
    price_ratio            DOUBLE PRECISION NOT NULL DEFAULT 1,
    tick_size              DOUBLE PRECISION NOT NULL DEFAULT 1,
    alpha                  DOUBLE PRECISION NOT NULL DEFAULT 0.0000240672,
    avg_spread_away        DOUBLE PRECISION NOT NULL DEFAULT 60,
    entry_spread           DOUBLE PRECISION NOT NULL DEFAULT 0.2,
    exit_spread            DOUBLE PRECISION NOT NULL DEFAULT 0.1,
    remove_spread          DOUBLE PRECISION NOT NULL DEFAULT 0.1,
    max_pair_position      INTEGER NOT NULL DEFAULT 1,
    hedge_timeout_millis   BIGINT NOT NULL DEFAULT 5000,
    cooldown_millis        BIGINT NOT NULL DEFAULT 3000,
    advanced_json          JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO strategy_pair_configs
    (strategy_id, leg1, leg2, price_ratio, tick_size, alpha, avg_spread_away,
     entry_spread, exit_spread, remove_spread, max_pair_position,
     hedge_timeout_millis, cooldown_millis)
VALUES
    ('TEST-STRAT-PAIR-01', 'ag2612', 'ag2706', 1, 1, 0.0000240672, 100,
     5, 2, 3, 1, 60000, 60000)
ON CONFLICT (strategy_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS strategy_common_configs (
    strategy_id          TEXT PRIMARY KEY REFERENCES strategies(id),
    size                 INTEGER NOT NULL DEFAULT 1,
    max_size             INTEGER NOT NULL DEFAULT 16,
    bid_size             INTEGER NOT NULL DEFAULT 4,
    ask_size             INTEGER NOT NULL DEFAULT 4,
    bid_max_size         INTEGER NOT NULL DEFAULT 32,
    ask_max_size         INTEGER NOT NULL DEFAULT 32,
    max_quote_level      INTEGER NOT NULL DEFAULT 3,
    supporting_orders    INTEGER NOT NULL DEFAULT 2,
    max_orders           INTEGER NOT NULL DEFAULT 2,
    max_traded_qty       INTEGER NOT NULL DEFAULT 0,
    cross_value          DOUBLE PRECISION NOT NULL DEFAULT 3,
    slop_ticks           DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    max_open_orders      INTEGER NOT NULL DEFAULT 2,
    max_loss             DOUBLE PRECISION NOT NULL DEFAULT 0,
    upnl_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    stop_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    closeout_before_end_minutes   INTEGER NOT NULL DEFAULT 3,
    aggressive_before_end_minutes INTEGER NOT NULL DEFAULT 1,
    closeout_time        TIME,
    aggressive_flat_time TIME,
    advanced_json        JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO strategy_common_configs
    (strategy_id, size, max_size, bid_size, ask_size, bid_max_size, ask_max_size,
     max_quote_level, supporting_orders, max_orders, max_traded_qty, cross_value,
     slop_ticks, max_open_orders, max_loss, upnl_loss, stop_loss,
     closeout_time, aggressive_flat_time, advanced_json)
VALUES
    ('TEST-STRAT-PAIR-01', 1, 16, 4, 4, 32, 32, 3, 2, 2, 0, 3,
     0.5, 2, 0, 0, 0, '14:57', '14:59', '{"fixSize":1,"oppQty":1000,"pilFactor":0,"absposThres":0}'::jsonb)
ON CONFLICT (strategy_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS common_config_defaults (
    config_key           TEXT PRIMARY KEY,
    size                 INTEGER NOT NULL DEFAULT 1,
    max_size             INTEGER NOT NULL DEFAULT 16,
    bid_size             INTEGER NOT NULL DEFAULT 4,
    ask_size             INTEGER NOT NULL DEFAULT 4,
    bid_max_size         INTEGER NOT NULL DEFAULT 32,
    ask_max_size         INTEGER NOT NULL DEFAULT 32,
    max_quote_level      INTEGER NOT NULL DEFAULT 3,
    supporting_orders    INTEGER NOT NULL DEFAULT 2,
    max_orders           INTEGER NOT NULL DEFAULT 2,
    max_traded_qty       INTEGER NOT NULL DEFAULT 0,
    cross_value          DOUBLE PRECISION NOT NULL DEFAULT 3,
    slop_ticks           DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    max_open_orders      INTEGER NOT NULL DEFAULT 2,
    max_loss             DOUBLE PRECISION NOT NULL DEFAULT 0,
    upnl_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    stop_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    closeout_before_end_minutes   INTEGER NOT NULL DEFAULT 3,
    aggressive_before_end_minutes INTEGER NOT NULL DEFAULT 1,
    closeout_time        TIME,
    aggressive_flat_time TIME,
    advanced_json        JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO common_config_defaults
    (config_key, size, max_size, bid_size, ask_size, bid_max_size, ask_max_size,
     max_quote_level, supporting_orders, max_orders, max_traded_qty, cross_value,
     slop_ticks, max_open_orders, max_loss, upnl_loss, stop_loss,
     closeout_time, aggressive_flat_time, advanced_json)
VALUES
    ('global', 1, 16, 4, 4, 32, 32, 3, 2, 2, 0, 3,
     0.5, 2, 0, 0, 0, '14:57', '14:59',
     '{"fixSize":1,"oppQty":1000,"pilFactor":0,"absposThres":0}'::jsonb)
ON CONFLICT (config_key) DO NOTHING;
