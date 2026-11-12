-- ============================================================
-- V2 indicator schema reset (debug/shadow only)
--
-- WARNING:
--   This script DESTROYS the old indicator tables and all their data.
--   It refuses to run unless the database name ends with _shadow.
--   Run only in the debug/shadow environment.
--
-- Old tables dropped:
--   indicator_versions
--   indicator_daily_history
--   indicator_values
--   indicator_defs
--
-- New model:
--   one indicator row per canonical spec, bound to one counterparty
--   no strategy-private indicators
--   catalog version/epoch/outbox
--   lease + fencing token
--   latest value + value history
--   strategy binding
--
-- This file is intentionally standalone. Do not put it in the normal
-- migration chain until the Java indicator code has been switched to the
-- new tables.
-- ============================================================

BEGIN;

DO $$
BEGIN
    IF current_database() NOT LIKE '%_shadow' THEN
        RAISE EXCEPTION
            'refusing destructive indicator reset outside *_shadow: %',
            current_database();
    END IF;
END $$;

-- ------------------------------------------------------------
-- 1. Drop old indicator tables
-- ------------------------------------------------------------

DROP TABLE IF EXISTS indicator_versions CASCADE;
DROP TABLE IF EXISTS indicator_daily_history CASCADE;
DROP TABLE IF EXISTS indicator_values CASCADE;
DROP TABLE IF EXISTS indicator_defs CASCADE;

-- Also drop new tables if this debug reset is rerun.
DROP TABLE IF EXISTS indicator_catalog_ack CASCADE;
DROP TABLE IF EXISTS indicator_engine CASCADE;
DROP TABLE IF EXISTS indicator_warmup_artifact CASCADE;
DROP TABLE IF EXISTS indicator_value_history CASCADE;
DROP TABLE IF EXISTS indicator_latest CASCADE;
DROP TABLE IF EXISTS strategy_indicator_binding CASCADE;
DROP TABLE IF EXISTS indicator_lease CASCADE;
DROP TABLE IF EXISTS indicator_catalog_outbox CASCADE;
DROP TABLE IF EXISTS indicator_catalog_state CASCADE;
DROP TABLE IF EXISTS indicator CASCADE;
DROP TABLE IF EXISTS indicator_operator CASCADE;
DROP SEQUENCE IF EXISTS indicator_lease_token_seq CASCADE;

-- Remove stale old indicator references from strategy config snapshots.
-- The new system uses strategy_indicator_binding, not config_json.indicators.
UPDATE strategies
SET config_json = config_json - 'indicators'
WHERE config_json ? 'indicators';

DO $$
BEGIN
    IF to_regclass('public.strategy_versions') IS NOT NULL THEN
        EXECUTE $sql$
            UPDATE strategy_versions
            SET config_json = config_json - 'indicators'
            WHERE config_json ? 'indicators'
        $sql$;
    END IF;
END $$;

-- ------------------------------------------------------------
-- 2. Operator metadata
-- ------------------------------------------------------------
-- The executable operator code still lives in the Java OperatorRegistry.
-- This table is the control-plane view of parameter schema/version.

CREATE TABLE indicator_operator (
    code            TEXT NOT NULL,
    version         INTEGER NOT NULL CHECK (version > 0),
    schema_json     JSONB NOT NULL DEFAULT '{}'::jsonb,
    code_hash       TEXT NOT NULL DEFAULT '',
    status          TEXT NOT NULL DEFAULT 'ACTIVE'
                    CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (code, version)
);

-- ------------------------------------------------------------
-- 3. Indicator spec
-- ------------------------------------------------------------

CREATE TABLE indicator (
    indicator_id        TEXT PRIMARY KEY,
    counterparty_id     TEXT NOT NULL,
    operator_code       TEXT NOT NULL,
    operator_version    INTEGER NOT NULL CHECK (operator_version > 0),
    key_schema_version  INTEGER NOT NULL DEFAULT 1 CHECK (key_schema_version > 0),

    inputs_json         JSONB NOT NULL,
    params_json         JSONB NOT NULL DEFAULT '{}'::jsonb,
    timeframe           TEXT NOT NULL CHECK (timeframe IN ('tick', '1s', '1m', '5m', '1d')),

    display_name        TEXT NOT NULL,
    display_key         TEXT NOT NULL,
    warmup_ref          TEXT,
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,

    -- Full canonical spec used to compute indicator_id/spec_hash.
    spec_json           JSONB NOT NULL,
    spec_hash           TEXT NOT NULL,

    created_by          TEXT NOT NULL DEFAULT 'system',
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_indicator_spec_hash UNIQUE (spec_hash),
    CONSTRAINT uq_indicator_counterparty_display_key
        UNIQUE (counterparty_id, display_key),
    CONSTRAINT ck_indicator_id_prefix
        CHECK (indicator_id LIKE 'ik1_%')
);

CREATE INDEX idx_indicator_counterparty_enabled
    ON indicator (counterparty_id, enabled);

CREATE INDEX idx_indicator_operator
    ON indicator (operator_code, operator_version);

-- ------------------------------------------------------------
-- 4. Catalog state and outbox
-- ------------------------------------------------------------

CREATE TABLE indicator_catalog_state (
    counterparty_id  TEXT PRIMARY KEY,
    catalog_epoch    TEXT NOT NULL,
    catalog_version  BIGINT NOT NULL DEFAULT 0 CHECK (catalog_version >= 0),
    checksum         TEXT NOT NULL DEFAULT '',
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE indicator_catalog_outbox (
    id               BIGSERIAL PRIMARY KEY,
    counterparty_id  TEXT NOT NULL,
    event_type       TEXT NOT NULL
                     CHECK (event_type IN ('CREATE', 'UPDATE', 'DELETE', 'DISABLE', 'ENABLE')),
    indicator_id     TEXT,
    payload_json     JSONB NOT NULL,
    status           TEXT NOT NULL DEFAULT 'PENDING'
                     CHECK (status IN ('PENDING', 'PUBLISHED', 'APPLIED', 'FAILED')),
    attempts         INTEGER NOT NULL DEFAULT 0,
    next_retry_at    TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at     TIMESTAMPTZ,
    applied_at       TIMESTAMPTZ
);

CREATE INDEX idx_indicator_outbox_pending
    ON indicator_catalog_outbox (counterparty_id, status, id)
    WHERE status IN ('PENDING', 'FAILED');

-- ------------------------------------------------------------
-- 5. Indicator engine registration and catalog ACK
-- ------------------------------------------------------------

CREATE TABLE indicator_engine (
    engine_id               TEXT PRIMARY KEY,
    counterparty_id         TEXT NOT NULL UNIQUE,
    agent_id                TEXT NOT NULL,
    hostname                TEXT NOT NULL DEFAULT '',
    status                  TEXT NOT NULL DEFAULT 'STOPPED'
                            CHECK (status IN ('STARTING', 'ACTIVE', 'STOPPED', 'FAILED')),
    applied_catalog_epoch   TEXT,
    applied_catalog_version BIGINT NOT NULL DEFAULT 0,
    applied_checksum        TEXT NOT NULL DEFAULT '',
    last_heartbeat          TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE indicator_catalog_ack (
    id               BIGSERIAL PRIMARY KEY,
    engine_id        TEXT NOT NULL,
    counterparty_id  TEXT NOT NULL,
    delta_id         TEXT NOT NULL,
    snapshot_id      TEXT,
    catalog_epoch    TEXT NOT NULL,
    catalog_version  BIGINT NOT NULL,
    status           TEXT NOT NULL
                     CHECK (status IN ('APPLIED', 'READY', 'REJECTED')),
    applied_checksum TEXT NOT NULL DEFAULT '',
    operator_set_hash TEXT NOT NULL DEFAULT '',
    error_code       TEXT NOT NULL DEFAULT '',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_indicator_catalog_ack
        UNIQUE (engine_id, delta_id, status)
);

CREATE INDEX idx_indicator_catalog_ack_counterparty
    ON indicator_catalog_ack (counterparty_id, catalog_version DESC);

-- ------------------------------------------------------------
-- 6. Lease / fencing
-- ------------------------------------------------------------

CREATE SEQUENCE indicator_lease_token_seq
    START WITH 1
    INCREMENT BY 1
    NO MAXVALUE
    CACHE 1;

CREATE TABLE indicator_lease (
    counterparty_id  TEXT PRIMARY KEY,
    lease_id         TEXT,
    owner_agent_id   TEXT,
    owner_engine_id  TEXT,
    producer_epoch   TEXT,
    fencing_token    BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    status           TEXT NOT NULL DEFAULT 'EXPIRED'
                     CHECK (status IN ('ACTIVE', 'FENCED', 'EXPIRED', 'RESTARTING')),
    expires_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_renew_at    TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_indicator_lease_expiry
    ON indicator_lease (status, expires_at);

-- ------------------------------------------------------------
-- 7. Strategy binding
-- ------------------------------------------------------------

CREATE TABLE strategy_indicator_binding (
    binding_id      BIGSERIAL PRIMARY KEY,
    strategy_id     TEXT NOT NULL REFERENCES strategies(id) ON DELETE CASCADE,
    indicator_id    TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    deployment_id   BIGINT,
    generation      BIGINT NOT NULL DEFAULT 1 CHECK (generation > 0),
    created_by      TEXT NOT NULL DEFAULT 'system',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_strategy_indicator_binding
    ON strategy_indicator_binding (
        strategy_id,
        indicator_id,
        COALESCE(deployment_id, 0)
    );

CREATE INDEX idx_strategy_indicator_binding_indicator
    ON strategy_indicator_binding (indicator_id);

-- ------------------------------------------------------------
-- 8. Latest value and history
-- ------------------------------------------------------------

CREATE TABLE indicator_latest (
    indicator_id      TEXT PRIMARY KEY REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    value             NUMERIC(20, 8),
    status            TEXT NOT NULL
                      CHECK (status IN ('OK', 'WARMUP', 'STALE', 'NO_DATA', 'STOPPED')),
    reason            TEXT NOT NULL DEFAULT '',
    event_as_of       TIMESTAMPTZ,
    last_input_as_of  TIMESTAMPTZ,
    published_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    time_source       TEXT NOT NULL DEFAULT 'LOCAL'
                      CHECK (time_source IN ('EXCHANGE', 'LOCAL', 'BAR_CLOSE')),
    next_expected_at  TIMESTAMPTZ,
    removed_at        TIMESTAMPTZ,
    invalidated_at    TIMESTAMPTZ,
    seq               BIGINT NOT NULL DEFAULT 0 CHECK (seq >= 0),
    producer_id       TEXT NOT NULL DEFAULT '',
    producer_epoch    TEXT NOT NULL DEFAULT '',
    fencing_token     BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    catalog_version   BIGINT NOT NULL DEFAULT 0 CHECK (catalog_version >= 0),
    key_schema_version INTEGER NOT NULL DEFAULT 1,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_indicator_latest_status
    ON indicator_latest (status, updated_at);

CREATE TABLE indicator_value_history (
    id               BIGSERIAL PRIMARY KEY,
    indicator_id     TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    event_as_of      TIMESTAMPTZ NOT NULL,
    value            NUMERIC(20, 8),
    status           TEXT NOT NULL
                     CHECK (status IN ('OK', 'WARMUP', 'STALE', 'NO_DATA', 'STOPPED')),
    reason           TEXT NOT NULL DEFAULT '',
    time_source      TEXT NOT NULL DEFAULT 'LOCAL'
                     CHECK (time_source IN ('EXCHANGE', 'LOCAL', 'BAR_CLOSE')),
    seq              BIGINT NOT NULL DEFAULT 0,
    producer_epoch   TEXT NOT NULL DEFAULT '',
    fencing_token    BIGINT NOT NULL DEFAULT 0,
    catalog_version  BIGINT NOT NULL DEFAULT 0,
    key_schema_version INTEGER NOT NULL DEFAULT 1,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_indicator_value_history_lookup
    ON indicator_value_history (indicator_id, event_as_of DESC);

-- ------------------------------------------------------------
-- 9. Warmup artifact metadata
-- ------------------------------------------------------------

CREATE TABLE indicator_warmup_artifact (
    indicator_id      TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    operator_version  INTEGER NOT NULL,
    artifact_version  TEXT NOT NULL,
    uri               TEXT NOT NULL,
    checksum          TEXT NOT NULL,
    from_ts           TIMESTAMPTZ,
    to_ts             TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (indicator_id, operator_version, artifact_version)
);

-- ------------------------------------------------------------
-- 10. Seed catalog/lease rows for existing counterparties
-- ------------------------------------------------------------

INSERT INTO indicator_catalog_state (
    counterparty_id,
    catalog_epoch,
    catalog_version,
    checksum
)
SELECT
    id,
    md5(random()::text || clock_timestamp()::text || id),
    0,
    ''
FROM venue_configs
ON CONFLICT (counterparty_id) DO NOTHING;

INSERT INTO indicator_lease (
    counterparty_id,
    lease_id,
    owner_agent_id,
    owner_engine_id,
    producer_epoch,
    fencing_token,
    status,
    expires_at,
    last_renew_at,
    updated_at
)
SELECT
    id,
    NULL,
    NULL,
    NULL,
    NULL,
    0,
    'EXPIRED',
    now(),
    NULL,
    now()
FROM venue_configs
ON CONFLICT (counterparty_id) DO NOTHING;

COMMIT;
