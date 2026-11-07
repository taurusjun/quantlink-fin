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
