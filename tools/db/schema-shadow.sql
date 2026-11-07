-- quantlink-fin shadow DB schema (P0 only)
-- Safe to drop/recreate: database name MUST end with _shadow.

CREATE TABLE IF NOT EXISTS users (
    id              BIGSERIAL PRIMARY KEY,
    username        TEXT NOT NULL UNIQUE,
    password_hash   TEXT NOT NULL,
    role            TEXT NOT NULL DEFAULT 'viewer',
    active          BOOLEAN NOT NULL DEFAULT TRUE,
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
    tick_size       NUMERIC(20, 6) NOT NULL DEFAULT 0.01,
    lot_size        INTEGER NOT NULL DEFAULT 1,
    active          BOOLEAN NOT NULL DEFAULT TRUE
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
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id)
);

CREATE TABLE IF NOT EXISTS audit_log (
    id              BIGSERIAL PRIMARY KEY,
    actor           TEXT NOT NULL,
    action          TEXT NOT NULL,
    target          TEXT,
    payload_json    JSONB NOT NULL DEFAULT '{}'::jsonb,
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
    status          TEXT NOT NULL DEFAULT 'UNKNOWN',
    pid             INTEGER,
    last_heartbeat  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS indicator_defs (
    id                  TEXT PRIMARY KEY,
    name                TEXT NOT NULL,
    indicator_type      TEXT NOT NULL,
    symbol              TEXT NOT NULL,
    strategy_id         TEXT REFERENCES strategies(id),
    timeframe           TEXT NOT NULL DEFAULT '1m',
    params_json         JSONB NOT NULL DEFAULT '{}'::jsonb,
    unit                TEXT NOT NULL DEFAULT '',
    color               TEXT NOT NULL DEFAULT '#f5a623',
    warning_threshold   NUMERIC(20, 6),
    critical_threshold  NUMERIC(20, 6),
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS indicator_values (
    indicator_id    TEXT NOT NULL REFERENCES indicator_defs(id) ON DELETE CASCADE,
    ts              TIMESTAMPTZ NOT NULL DEFAULT now(),
    value           NUMERIC(20, 6),
    status          TEXT NOT NULL DEFAULT 'OK',
    message         TEXT NOT NULL DEFAULT '',
    PRIMARY KEY (indicator_id, ts)
);

CREATE INDEX IF NOT EXISTS idx_indicator_values_id_ts
    ON indicator_values (indicator_id, ts DESC);

CREATE TABLE IF NOT EXISTS system_state (
    key         TEXT PRIMARY KEY,
    value       TEXT NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS trades (
    trade_id        TEXT PRIMARY KEY,
    client_order_id BIGINT NOT NULL,
    instrument_id   TEXT NOT NULL,
    side            TEXT NOT NULL,
    price           NUMERIC(20, 6) NOT NULL,
    qty             INTEGER NOT NULL,
    fee             NUMERIC(20, 6) NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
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
    venue_type      TEXT NOT NULL CHECK (venue_type IN ('SIM', 'CTP')),
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    front_address   TEXT NOT NULL DEFAULT '',
    md_address      TEXT NOT NULL DEFAULT '',
    broker_id       TEXT NOT NULL DEFAULT '',
    investor_id     TEXT NOT NULL DEFAULT '',
    sort_order      INTEGER NOT NULL DEFAULT 100,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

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

CREATE TABLE IF NOT EXISTS agent_account_bindings (
    binding_id      BIGSERIAL PRIMARY KEY,
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    venue_id        TEXT NOT NULL REFERENCES venue_configs(id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    adapter_kind    TEXT NOT NULL DEFAULT 'CTP',
    process_key     TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'PENDING',
    lease_epoch     BIGINT NOT NULL DEFAULT 0,
    order_stream    INTEGER NOT NULL,
    cancel_stream   INTEGER NOT NULL,
    update_stream   INTEGER NOT NULL,
    trade_stream    INTEGER NOT NULL,
    md_stream       INTEGER,
    config_hash     TEXT NOT NULL DEFAULT '',
    activated_at    TIMESTAMPTZ,
    released_at     TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_single_active_binding
ON agent_account_bindings(account_id)
WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING');

CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_account_active
ON agent_account_bindings(agent_id, account_id)
WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING');

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_order_stream
ON agent_account_bindings(order_stream)
WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING');

CREATE SEQUENCE IF NOT EXISTS fencing_token_seq START 1;

CREATE TABLE IF NOT EXISTS agent_leases (
    lease_id        UUID PRIMARY KEY,
    resource_type   TEXT NOT NULL,
    resource_id     TEXT NOT NULL,
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    binding_id      BIGINT NOT NULL REFERENCES agent_account_bindings(binding_id),
    fencing_token   BIGINT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'ACTIVE',
    acquired_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL,
    heartbeat_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_single_active_lease
ON agent_leases(resource_type, resource_id)
WHERE status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS order_routes (
    route_id        TEXT PRIMARY KEY,
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    venue_id        TEXT NOT NULL REFERENCES venue_configs(id),
    binding_id      BIGINT NOT NULL REFERENCES agent_account_bindings(binding_id),
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    fencing_token   BIGINT NOT NULL,
    aeron_channel   TEXT NOT NULL DEFAULT 'aeron:ipc',
    order_stream    INTEGER NOT NULL,
    cancel_stream   INTEGER NOT NULL,
    update_stream   INTEGER NOT NULL,
    trade_stream    INTEGER NOT NULL,
    status          TEXT NOT NULL DEFAULT 'ACTIVE',
    valid_from      TIMESTAMPTZ NOT NULL DEFAULT now(),
    valid_to        TIMESTAMPTZ
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_order_route_active_account
ON order_routes(account_id)
WHERE status = 'ACTIVE';

CREATE UNIQUE INDEX IF NOT EXISTS uq_order_route_active_order_stream
ON order_routes(order_stream)
WHERE status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS strategy_deployments (
    deployment_id   BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL REFERENCES strategies(id),
    strategy_version TEXT NOT NULL,
    config_hash     TEXT NOT NULL DEFAULT '',
    target_binding_id BIGINT NOT NULL REFERENCES agent_account_bindings(binding_id),
    target_agent_id TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    generation      BIGINT NOT NULL DEFAULT 1,
    desired_state   TEXT NOT NULL DEFAULT 'RUNNING',
    actual_state    TEXT NOT NULL DEFAULT 'UNKNOWN',
    status          TEXT NOT NULL DEFAULT 'PENDING',
    ack_at          TIMESTAMPTZ,
    error           TEXT NOT NULL DEFAULT '',
    rollback_of     BIGINT,
    requested_by    TEXT NOT NULL DEFAULT 'system',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_deployment_per_strategy_account
ON strategy_deployments(strategy_id, account_id)
WHERE status IN ('PENDING', 'PUSHED', 'ACKED', 'ACTIVE');

ALTER TABLE accounts ADD COLUMN IF NOT EXISTS venue_id TEXT REFERENCES venue_configs(id);
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS investor_id TEXT NOT NULL DEFAULT '';
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS broker_id TEXT NOT NULL DEFAULT '';
ALTER TABLE accounts ADD COLUMN IF NOT EXISTS status TEXT NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE orders ADD COLUMN IF NOT EXISTS venue_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS binding_id BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS agent_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS route_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS fencing_token BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS exchange_order_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS ors_instances (
    ors_id          TEXT PRIMARY KEY,
    agent_id        TEXT NOT NULL REFERENCES runtime_agents(agent_id),
    venue_id        TEXT NOT NULL REFERENCES venue_configs(id),
    account_id      TEXT NOT NULL REFERENCES accounts(id),
    adapter_kind    TEXT NOT NULL DEFAULT 'CTP',
    process_key     TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'PENDING',
    fencing_token   BIGINT NOT NULL DEFAULT 0,
    order_stream    INTEGER NOT NULL DEFAULT 0,
    cancel_stream   INTEGER NOT NULL DEFAULT 0,
    update_stream   INTEGER NOT NULL DEFAULT 0,
    trade_stream    INTEGER NOT NULL DEFAULT 0,
    md_stream       INTEGER,
    config_hash     TEXT NOT NULL DEFAULT '',
    last_heartbeat  TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_single_active_ors
ON ors_instances(account_id)
WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING');

CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_single_active_ors
ON ors_instances(agent_id)
WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING');

ALTER TABLE strategy_deployments ADD COLUMN IF NOT EXISTS target_ors_id TEXT REFERENCES ors_instances(ors_id);
ALTER TABLE orders ADD COLUMN IF NOT EXISTS ors_id TEXT;
