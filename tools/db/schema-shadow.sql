-- quantlink-fin shadow DB schema (P0 only)
-- Safe to drop/recreate: database name MUST end with _shadow.

CREATE TABLE IF NOT EXISTS users (
    id              BIGSERIAL PRIMARY KEY,
    username        TEXT NOT NULL UNIQUE,
    password_hash   TEXT NOT NULL,
    role            TEXT NOT NULL DEFAULT 'viewer',
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    preferred_ors_id TEXT,
    preferred_account_id TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS accounts (
    id              TEXT PRIMARY KEY,
    name            TEXT NOT NULL,
    broker          TEXT NOT NULL DEFAULT 'SIM',
    balance         NUMERIC(20, 4) NOT NULL DEFAULT 0,
    available       NUMERIC(20, 4) NOT NULL DEFAULT 0,
    margin          NUMERIC(20, 4) NOT NULL DEFAULT 0,
    account_type    TEXT NOT NULL DEFAULT 'TRADING',
    active          BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS instruments (
    id              TEXT PRIMARY KEY,
    exchange        TEXT NOT NULL,
    product         TEXT NOT NULL,
    instrument_type TEXT NOT NULL CHECK (instrument_type IN ('FUTURE', 'OPTION')),
    underlying_id   TEXT,
    expiry          INTEGER,
    strike          NUMERIC(20, 6),
    call_put        CHAR(1),
    multiplier      INTEGER NOT NULL DEFAULT 1,
    tick_size       NUMERIC(20, 6) NOT NULL CHECK (tick_size > 0),
    lot_size        INTEGER NOT NULL DEFAULT 1,
    active          BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS instrument_trading_sessions (
    instrument_id TEXT NOT NULL REFERENCES instruments(id),
    session_type  TEXT NOT NULL CHECK (session_type IN ('DAY', 'NIGHT')),
    start_time    TIME NOT NULL,
    end_time      TIME NOT NULL,
    PRIMARY KEY (instrument_id, session_type)
);

CREATE TABLE IF NOT EXISTS strategies (
    id              TEXT PRIMARY KEY,
    name            TEXT NOT NULL,
    strategy_type   TEXT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'DRAFT',
    version         TEXT NOT NULL DEFAULT 'v0.1.0',
    config_json     JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE SEQUENCE IF NOT EXISTS client_order_id_seq START WITH 900000000000;

CREATE TABLE IF NOT EXISTS orders (
    id              BIGSERIAL PRIMARY KEY,
    client_order_id BIGINT NOT NULL UNIQUE,
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    instrument_id   TEXT NOT NULL REFERENCES instruments(id),
    side            CHAR(1) NOT NULL CHECK (side IN ('B', 'S')),
    offset_flag     TEXT NOT NULL DEFAULT 'OPEN',
    price           NUMERIC(20, 6) NOT NULL DEFAULT 0,
    qty             INTEGER NOT NULL,
    filled_qty      INTEGER NOT NULL DEFAULT 0,
    status          TEXT NOT NULL DEFAULT 'NEW',
    source          TEXT NOT NULL DEFAULT 'test',
    venue           TEXT NOT NULL DEFAULT 'SIM',
    strategy_id     TEXT REFERENCES strategies(id),
    request_id      TEXT,
    error_msg       TEXT NOT NULL DEFAULT '',
    cancel_attempts INTEGER NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS positions (
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    instrument_id   TEXT NOT NULL REFERENCES instruments(id),
    long_qty        INTEGER NOT NULL DEFAULT 0,
    short_qty       INTEGER NOT NULL DEFAULT 0,
    today_long      INTEGER NOT NULL DEFAULT 0,
    today_short     INTEGER NOT NULL DEFAULT 0,
    yesterday_long  INTEGER NOT NULL DEFAULT 0,
    yesterday_short INTEGER NOT NULL DEFAULT 0,
    avg_price       NUMERIC(20, 6) NOT NULL DEFAULT 0,
    long_avg_price  NUMERIC(20, 6) NOT NULL DEFAULT 0,
    short_avg_price NUMERIC(20, 6) NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id)
);

CREATE TABLE IF NOT EXISTS audit_log (
    id              BIGSERIAL PRIMARY KEY,
    actor           TEXT NOT NULL,
    action          TEXT NOT NULL,
    target          TEXT,
    payload_json    JSONB NOT NULL DEFAULT '{}'::jsonb,
    request_id      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_orders_account ON orders(account_id, created_at);
CREATE INDEX IF NOT EXISTS idx_audit_created ON audit_log(created_at);

CREATE TABLE IF NOT EXISTS deployments (
    id              BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL,
    version         TEXT NOT NULL,
    target          TEXT NOT NULL,
    mode            TEXT NOT NULL DEFAULT 'SHADOW',
    status          TEXT NOT NULL DEFAULT 'PENDING',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS runtime_instances (
    instance_id     TEXT PRIMARY KEY,
    strategy_id     TEXT NOT NULL,
    actual_version  TEXT NOT NULL,
    version_hash    TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'UNKNOWN',
    pid             INTEGER,
    last_heartbeat  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS system_state (
    key         TEXT PRIMARY KEY,
    value       TEXT NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS trades (
    trade_id        TEXT NOT NULL,
    account_id      TEXT NOT NULL DEFAULT 'UNKNOWN',
    trading_day     DATE NOT NULL DEFAULT CURRENT_DATE,
    client_order_id BIGINT NOT NULL,
    instrument_id   TEXT NOT NULL,
    side            TEXT NOT NULL,
    price           NUMERIC(20, 6) NOT NULL,
    qty             INTEGER NOT NULL,
    fee             NUMERIC(20, 6) NOT NULL DEFAULT 0,
    request_id      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Trades that existed when incremental reconciliation started. They are
-- venue truth but predate the local ledger baseline.
CREATE TABLE IF NOT EXISTS ctp_trade_baseline (
    account_id      TEXT NOT NULL,
    trading_day     DATE NOT NULL,
    trade_id        TEXT NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, trading_day, trade_id)
);

CREATE TABLE IF NOT EXISTS shadow_orders (
    id              BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL,
    instrument_id   TEXT NOT NULL,
    side            TEXT NOT NULL,
    price           NUMERIC(20, 6) NOT NULL,
    qty             INTEGER NOT NULL,
    signal          TEXT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'SHADOW_RECORDED',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS venue_configs (
    id              TEXT PRIMARY KEY,
    name            TEXT NOT NULL,
    venue_type      TEXT NOT NULL CHECK (venue_type IN ('SIM', 'CTP', 'REPLAY')),
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    front_address   TEXT NOT NULL DEFAULT '',
    md_address      TEXT NOT NULL DEFAULT '',
    broker_id       TEXT NOT NULL DEFAULT '',
    investor_id     TEXT NOT NULL DEFAULT '',
    sort_order      INTEGER NOT NULL DEFAULT 100,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Supported venues. SimLocal is retired; SimVenue is the simulated venue.
INSERT INTO venue_configs (id, name, venue_type, broker_id, investor_id, sort_order)
VALUES
    ('SIMVENUE', 'SimVenue 模拟柜台', 'SIM', '', '', 10),
    ('SIMNOW', 'SimNow 仿真', 'CTP', '9999', '142266', 20),
    ('SIMGUOSHENG', '国盛期货仿真', 'CTP', '88888', '99000943', 30)
ON CONFLICT (id) DO NOTHING;

-- Optional SimNow 7x24 test source: second SimNow environment, same broker/investor.
INSERT INTO venue_configs
    (id, name, venue_type, enabled, front_address, md_address, broker_id, investor_id, sort_order)
VALUES
    ('SIMNOW7X24', 'SimNow7x24', 'CTP', TRUE,
     'tcp://182.254.243.31:40001', 'tcp://182.254.243.31:40011',
     '9999', '142266', 25)
ON CONFLICT (id) DO NOTHING;


CREATE TABLE IF NOT EXISTS runtime_agents (
    agent_id        TEXT PRIMARY KEY,
    display_name    TEXT NOT NULL,
    hostname        TEXT NOT NULL,
    endpoint        TEXT NOT NULL DEFAULT '',
    agent_version   TEXT NOT NULL DEFAULT '0.1.0',
    capabilities    JSONB NOT NULL DEFAULT '{}'::jsonb,
    status          TEXT NOT NULL DEFAULT 'REGISTERED',
    boot_id         UUID,
    last_heartbeat  TIMESTAMPTZ,
    load_json       JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS strategy_deployments (
    deployment_id   BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    strategy_version TEXT NOT NULL,
    config_hash     TEXT NOT NULL DEFAULT '',
    target_agent_id TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    generation      BIGINT NOT NULL DEFAULT 1,
    desired_state   TEXT NOT NULL DEFAULT 'RUNNING',
    actual_state    TEXT NOT NULL DEFAULT 'STOPPED',
    status          TEXT NOT NULL DEFAULT 'INACTIVE',
    ack_at          TIMESTAMPTZ,
    error           TEXT NOT NULL DEFAULT '',
    rollback_of     BIGINT,
    requested_by    TEXT NOT NULL DEFAULT 'system',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_deployment_per_strategy_account
ON strategy_deployments(strategy_id, account_id);

ALTER TABLE accounts ADD COLUMN IF NOT EXISTS venue_id TEXT REFERENCES venue_configs(id);
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS investor_id TEXT NOT NULL DEFAULT '';
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS broker_id TEXT NOT NULL DEFAULT '';
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS status TEXT NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now();

ALTER TABLE orders ADD COLUMN IF NOT EXISTS venue_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS binding_id BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS agent_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS route_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS fencing_token BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS exchange_order_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ;

CREATE SEQUENCE IF NOT EXISTS fencing_token_seq START 1000;

CREATE TABLE IF NOT EXISTS ors_instances (
    ors_id          TEXT PRIMARY KEY,
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    venue_id        TEXT NOT NULL REFERENCES venue_configs(id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    adapter_kind    TEXT NOT NULL DEFAULT 'CTP',
    process_key     TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'STOPPED',
    pid             BIGINT NOT NULL DEFAULT 0,
    started_at      TIMESTAMPTZ,
    error           TEXT NOT NULL DEFAULT '',
    fencing_token   BIGINT NOT NULL DEFAULT 0,
    order_channel   TEXT NOT NULL DEFAULT 'aeron:ipc',
    order_stream    INTEGER NOT NULL DEFAULT 0,
    cancel_channel  TEXT NOT NULL DEFAULT 'aeron:ipc',
    cancel_stream   INTEGER NOT NULL DEFAULT 0,
    update_channel  TEXT NOT NULL DEFAULT 'aeron:ipc',
    update_stream   INTEGER NOT NULL DEFAULT 0,
    trade_channel   TEXT NOT NULL DEFAULT 'aeron:ipc',
    trade_stream    INTEGER NOT NULL DEFAULT 0,
    md_channel      TEXT NOT NULL DEFAULT 'aeron:ipc',
    md_stream       INTEGER,
    position_channel TEXT NOT NULL DEFAULT 'aeron:ipc',
    position_stream  INTEGER NOT NULL DEFAULT 0,
    session_channel  TEXT NOT NULL DEFAULT 'aeron:ipc',
    session_stream   INTEGER NOT NULL DEFAULT 0,
    account_stream   INTEGER NOT NULL DEFAULT 2007,
    order_snapshot_stream INTEGER NOT NULL DEFAULT 2008,
    trade_snapshot_stream INTEGER NOT NULL DEFAULT 2009,
    config_hash     TEXT NOT NULL DEFAULT '',
    last_heartbeat  TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_single_ors
ON ors_instances(account_id);

CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_single_ors
ON ors_instances(agent_id);

ALTER TABLE strategy_deployments ADD COLUMN IF NOT EXISTS target_ors_id TEXT REFERENCES ors_instances(ors_id);
ALTER TABLE orders ADD COLUMN IF NOT EXISTS ors_id TEXT;

CREATE TABLE IF NOT EXISTS position_history (
    id              BIGSERIAL PRIMARY KEY,
    account_id      TEXT NOT NULL,
    ors_id          TEXT,
    snapshot_json   JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS agent_strategy_bindings (
    binding_id      BIGSERIAL PRIMARY KEY,
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    ors_id          TEXT NOT NULL REFERENCES ors_instances(ors_id),
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    strategy_version TEXT NOT NULL DEFAULT 'v0.1.0',
    status          TEXT NOT NULL DEFAULT 'ACTIVE',
    process_key     TEXT NOT NULL DEFAULT '',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (agent_id, strategy_id),
    UNIQUE (strategy_id)
);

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
    reason_code     TEXT NOT NULL DEFAULT '',
    fingerprint     TEXT NOT NULL DEFAULT '',
    severity        TEXT NOT NULL DEFAULT 'P1',
    occurrence_count INTEGER NOT NULL DEFAULT 1,
    last_seen       TIMESTAMPTZ NOT NULL DEFAULT now(),
    status          TEXT NOT NULL DEFAULT 'NEW',
    request_id      TEXT,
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
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    trade_date      DATE NOT NULL,
    strategy_version TEXT NOT NULL DEFAULT 'v0.1.0',
    deployment_id   BIGINT,
    deployment_generation BIGINT,
    config_hash     TEXT,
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
    fee_money_open   DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_money_close  DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_money_close_today DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_volume_open  DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_volume_close DOUBLE PRECISION NOT NULL DEFAULT 0,
    fee_volume_close_today DOUBLE PRECISION NOT NULL DEFAULT 0,
    multiplier       DOUBLE PRECISION NOT NULL DEFAULT 1,
    prev_settle      DOUBLE PRECISION NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id)
);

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


-- Audit is append-only: application writes only; UPDATE/DELETE are rejected.
CREATE OR REPLACE FUNCTION prevent_audit_mutation()
RETURNS trigger AS $audit$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$audit$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_audit_append_only ON audit_log;
CREATE TRIGGER trg_audit_append_only
BEFORE UPDATE OR DELETE ON audit_log
FOR EACH ROW EXECUTE FUNCTION prevent_audit_mutation();


CREATE TABLE IF NOT EXISTS instrument_margins (
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    instrument_id   TEXT NOT NULL REFERENCES instruments(id),
    exchange        TEXT NOT NULL DEFAULT '',
    hedge_flag      TEXT NOT NULL DEFAULT 'SPECULATION',
    long_margin_ratio_by_money   DOUBLE PRECISION NOT NULL DEFAULT 0,
    long_margin_ratio_by_volume  DOUBLE PRECISION NOT NULL DEFAULT 0,
    short_margin_ratio_by_money  DOUBLE PRECISION NOT NULL DEFAULT 0,
    short_margin_ratio_by_volume DOUBLE PRECISION NOT NULL DEFAULT 0,
    is_relative     BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id, hedge_flag)
);


CREATE TABLE IF NOT EXISTS ledger_entries (
    id              BIGSERIAL PRIMARY KEY,
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    trade_id        TEXT,
    entry_type      TEXT NOT NULL,
    direction       TEXT NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    ledger_account  TEXT NOT NULL,
    amount          NUMERIC(20, 4) NOT NULL CHECK (amount >= 0),
    currency        TEXT NOT NULL DEFAULT 'CNY',
    description     TEXT NOT NULL DEFAULT '',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (account_id, trade_id, entry_type, direction)
);

CREATE INDEX IF NOT EXISTS idx_ledger_account_created
    ON ledger_entries (account_id, created_at DESC);

DROP TRIGGER IF EXISTS trg_ledger_append_only ON ledger_entries;
CREATE TRIGGER trg_ledger_append_only
BEFORE UPDATE OR DELETE ON ledger_entries
FOR EACH ROW EXECUTE FUNCTION prevent_audit_mutation();


CREATE TABLE IF NOT EXISTS account_daily_settlements (
    account_id    TEXT NOT NULL REFERENCES accounts(id),
    trading_day   INTEGER NOT NULL,
    total_pnl     NUMERIC(20, 4) NOT NULL DEFAULT 0,
    margin        NUMERIC(20, 4) NOT NULL DEFAULT 0,
    details_json  JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, trading_day)
);


CREATE TABLE IF NOT EXISTS account_risk_limits (
    account_id          TEXT PRIMARY KEY REFERENCES accounts(id),
    max_open_orders     INTEGER NOT NULL DEFAULT 0,
    max_traded_qty      BIGINT NOT NULL DEFAULT 0,
    max_gross_position  INTEGER NOT NULL DEFAULT 0,
    max_notional        NUMERIC(20, 4) NOT NULL DEFAULT 0,
    max_daily_loss      NUMERIC(20, 4) NOT NULL DEFAULT 0,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);


CREATE TABLE IF NOT EXISTS aeron_consumer_positions (
    consumer    TEXT NOT NULL,
    stream_id   INTEGER NOT NULL,
    position    BIGINT NOT NULL DEFAULT 0,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, stream_id)
);


ALTER TABLE orders ADD COLUMN IF NOT EXISTS order_type TEXT NOT NULL DEFAULT 'LIMIT';
ALTER TABLE orders ADD COLUMN IF NOT EXISTS time_in_force TEXT NOT NULL DEFAULT 'DAY';
ALTER TABLE orders ADD COLUMN IF NOT EXISTS reduce_only BOOLEAN NOT NULL DEFAULT FALSE;


CREATE TABLE IF NOT EXISTS strategy_deployment_history (
    id              BIGSERIAL PRIMARY KEY,
    deployment_id   BIGINT NOT NULL REFERENCES strategy_deployments(deployment_id),
    strategy_version TEXT NOT NULL,
    config_hash     TEXT NOT NULL DEFAULT '',
    generation      BIGINT NOT NULL,
    requested_by    TEXT NOT NULL DEFAULT 'system',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);


ALTER TABLE orders ADD COLUMN IF NOT EXISTS trading_day DATE NOT NULL DEFAULT CURRENT_DATE;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS trading_day DATE NOT NULL DEFAULT CURRENT_DATE;
CREATE INDEX IF NOT EXISTS idx_orders_trading_day ON orders (account_id, trading_day);
CREATE INDEX IF NOT EXISTS idx_trades_trading_day ON trades (trading_day);

-- strategy_daily_state is per trading day, not just a single mutable row.
ALTER TABLE strategy_daily_state DROP CONSTRAINT IF EXISTS strategy_daily_state_pkey;
ALTER TABLE strategy_daily_state ADD PRIMARY KEY (strategy_id, trade_date);


CREATE TABLE IF NOT EXISTS change_approvals (
    approval_id   BIGSERIAL PRIMARY KEY,
    action        TEXT NOT NULL,
    target        TEXT NOT NULL,
    payload_json  JSONB NOT NULL DEFAULT '{}'::jsonb,
    status        TEXT NOT NULL DEFAULT 'PENDING'
                  CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    requested_by  TEXT NOT NULL,
    approved_by   TEXT NOT NULL DEFAULT '',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    approved_at   TIMESTAMPTZ
);


ALTER TABLE orders ADD COLUMN IF NOT EXISTS last_update_ts BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS last_update_seq BIGINT NOT NULL DEFAULT 0;


ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS silenced_until TIMESTAMPTZ;
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS silenced_by TEXT NOT NULL DEFAULT '';


ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS prev_hash TEXT;
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS entry_hash TEXT;

CREATE OR REPLACE FUNCTION audit_hash_chain()
RETURNS trigger AS $audit_hash$
DECLARE
    previous TEXT;
BEGIN
    -- Serialize the chain: concurrent writers must not share a prev_hash.
    PERFORM pg_advisory_xact_lock(hashtextextended('audit_log_hash_chain', 0));
    IF NEW.id IS NULL THEN
        NEW.id := nextval(pg_get_serial_sequence('audit_log', 'id'));
    END IF;
    NEW.created_at := COALESCE(NEW.created_at, now());
    SELECT entry_hash INTO previous FROM audit_log ORDER BY id DESC LIMIT 1;
    NEW.prev_hash := COALESCE(previous, '');
    -- convert_to, not ::bytea: the cast reads backslashes as escapes, so a \" or \n inside
    -- payload_json made the insert (and the request writing it) fail.
    NEW.entry_hash := encode(sha256(convert_to(
        COALESCE(NEW.prev_hash, '') || NEW.id::text || '|' ||
        COALESCE(NEW.actor, '') || '|' || COALESCE(NEW.action, '') || '|' ||
        COALESCE(NEW.target, '') || '|' || COALESCE(NEW.payload_json::text, '{}') || '|' ||
        COALESCE(NEW.request_id, '') || '|' || NEW.created_at::text, 'UTF8')), 'hex');
    RETURN NEW;
END;
$audit_hash$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_audit_hash_chain ON audit_log;
CREATE TRIGGER trg_audit_hash_chain
BEFORE INSERT ON audit_log
FOR EACH ROW EXECUTE FUNCTION audit_hash_chain();


CREATE TABLE IF NOT EXISTS reconciliation_status (
    scope_type           TEXT NOT NULL,
    scope_id             TEXT NOT NULL,
    passed               BOOLEAN NOT NULL,
    issue_count          INTEGER NOT NULL DEFAULT 0,
    issues_json          JSONB NOT NULL DEFAULT '[]'::jsonb,
    last_success_at      TIMESTAMPTZ,
    consecutive_failures INTEGER NOT NULL DEFAULT 0,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (scope_type, scope_id)
);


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


CREATE TABLE IF NOT EXISTS system_alerts (
    id              BIGSERIAL PRIMARY KEY,
    name            TEXT NOT NULL UNIQUE,
    severity        TEXT NOT NULL DEFAULT 'P2',
    status          TEXT NOT NULL DEFAULT 'NEW'
                    CHECK (status IN ('NEW', 'ACK', 'SILENCED', 'RESOLVED')),
    message         TEXT NOT NULL DEFAULT '',
    value           DOUBLE PRECISION NOT NULL DEFAULT 0,
    runbook_url     TEXT NOT NULL DEFAULT '',
    first_seen      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen       TIMESTAMPTZ NOT NULL DEFAULT now(),
    acked_by        TEXT NOT NULL DEFAULT '',
    acked_at        TIMESTAMPTZ,
    silenced_by     TEXT NOT NULL DEFAULT '',
    silenced_until  TIMESTAMPTZ,
    resolved_at     TIMESTAMPTZ
);


ALTER TABLE ledger_entries DROP CONSTRAINT IF EXISTS ledger_entries_trade_id_entry_type_direction_key;
ALTER TABLE ledger_entries
    ADD CONSTRAINT ledger_entries_account_trade_type_direction_key
    UNIQUE (account_id, trade_id, entry_type, direction);


-- P0-07: tradeId is unique per account and trading day, not globally.
ALTER TABLE trades ADD COLUMN IF NOT EXISTS account_id TEXT NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE trades ADD COLUMN IF NOT EXISTS trading_day DATE NOT NULL DEFAULT CURRENT_DATE;
UPDATE trades t SET account_id = o.account_id,
    trading_day = COALESCE(o.trading_day, t.created_at::date)
FROM orders o WHERE o.client_order_id = t.client_order_id
  AND (t.account_id = 'UNKNOWN' OR t.trading_day = CURRENT_DATE);
ALTER TABLE trades DROP CONSTRAINT IF EXISTS trades_pkey;
ALTER TABLE trades ADD PRIMARY KEY (account_id, trading_day, trade_id);


-- P0-09: long and short legs keep independent average prices. A single
-- avg_price cannot value a locked (long + short) CTP position correctly.
ALTER TABLE positions ADD COLUMN IF NOT EXISTS long_avg_price NUMERIC(20, 6) NOT NULL DEFAULT 0;
ALTER TABLE positions ADD COLUMN IF NOT EXISTS short_avg_price NUMERIC(20, 6) NOT NULL DEFAULT 0;
UPDATE positions SET long_avg_price = avg_price
WHERE long_qty > 0 AND long_avg_price = 0;
UPDATE positions SET short_avg_price = avg_price
WHERE short_qty > 0 AND short_avg_price = 0;


-- P0-09: authoritative CTP account-equity snapshots used for venue reconciliation.
CREATE TABLE IF NOT EXISTS account_snapshots (
    id              BIGSERIAL PRIMARY KEY,
    account_id      TEXT NOT NULL,
    balance         NUMERIC(20, 4) NOT NULL,
    available       NUMERIC(20, 4) NOT NULL,
    margin          NUMERIC(20, 4) NOT NULL,
    commission      NUMERIC(20, 4) NOT NULL DEFAULT 0,
    snapshot_at     TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_account_snapshots_account_time
    ON account_snapshots (account_id, snapshot_at DESC);


-- P1-05: runners allocate disjoint 12-digit client order id blocks at startup.
CREATE TABLE IF NOT EXISTS order_id_blocks (
    singleton   BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    next_base   BIGINT NOT NULL
);
INSERT INTO order_id_blocks (singleton, next_base)
VALUES (TRUE, 100000000000)
ON CONFLICT (singleton) DO NOTHING;


-- P0-06: durable consumer failure evidence; replay position is held back until
-- every in-memory retry succeeds, so these rows are diagnostic, not the only
-- recovery path.
CREATE TABLE IF NOT EXISTS aeron_consumer_failures (
    id           BIGSERIAL PRIMARY KEY,
    consumer     TEXT NOT NULL,
    stream_id    INTEGER NOT NULL DEFAULT 0,
    event_type   TEXT NOT NULL,
    event_key    TEXT NOT NULL,
    payload      TEXT NOT NULL DEFAULT '',
    error        TEXT NOT NULL DEFAULT '',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at  TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_aeron_consumer_failures_open
    ON aeron_consumer_failures (event_type, event_key) WHERE resolved_at IS NULL;


-- P0-10: CTP ReqQryOrder/ReqQryTrade snapshots used for venue reconciliation.
CREATE TABLE IF NOT EXISTS ctp_order_snapshots (
    account_id      TEXT NOT NULL,
    client_order_id BIGINT NOT NULL,
    instrument_id   TEXT NOT NULL DEFAULT '',
    exchange_id     TEXT NOT NULL DEFAULT '',
    order_sys_id    TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'NEW',
    price           NUMERIC(20, 6) NOT NULL DEFAULT 0,
    qty             INTEGER NOT NULL DEFAULT 0,
    filled_qty      INTEGER NOT NULL DEFAULT 0,
    remaining_qty   INTEGER NOT NULL DEFAULT 0,
    trading_day     DATE,
    snapshot_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, client_order_id)
);
CREATE INDEX IF NOT EXISTS idx_ctp_order_snapshots_account
    ON ctp_order_snapshots (account_id, snapshot_at DESC);

CREATE TABLE IF NOT EXISTS ctp_trade_snapshots (
    account_id      TEXT NOT NULL,
    trading_day     DATE NOT NULL,
    trade_id        TEXT NOT NULL,
    client_order_id BIGINT NOT NULL,
    instrument_id   TEXT NOT NULL DEFAULT '',
    exchange_id     TEXT NOT NULL DEFAULT '',
    side            CHAR(1) NOT NULL DEFAULT 'B',
    price           NUMERIC(20, 6) NOT NULL DEFAULT 0,
    qty             INTEGER NOT NULL DEFAULT 0,
    snapshot_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, trading_day, trade_id)
);
CREATE INDEX IF NOT EXISTS idx_ctp_trade_snapshots_account
    ON ctp_trade_snapshots (account_id, trading_day, snapshot_at DESC);

CREATE TABLE IF NOT EXISTS ctp_snapshot_state (
    account_id      TEXT NOT NULL,
    kind            TEXT NOT NULL,
    snapshot_at     TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (account_id, kind)
);


-- P1-01: reconciliation history for STRATEGY and ACCOUNT scopes.
CREATE TABLE IF NOT EXISTS reconciliation_runs (
    id           BIGSERIAL PRIMARY KEY,
    scope_type   TEXT NOT NULL,
    scope_id     TEXT NOT NULL,
    passed       BOOLEAN NOT NULL,
    issue_count  INTEGER NOT NULL DEFAULT 0,
    issues_json  JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_reconciliation_runs_scope
    ON reconciliation_runs (scope_type, scope_id, created_at DESC);


-- TRD-P0-07: request id is idempotent for manual/HTTP order submission.
CREATE UNIQUE INDEX IF NOT EXISTS idx_orders_request_id_unique
    ON orders (request_id) WHERE request_id IS NOT NULL AND request_id <> '';


ALTER TABLE account_risk_limits
    ADD COLUMN IF NOT EXISTS max_daily_loss NUMERIC(20, 4) NOT NULL DEFAULT 0;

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
