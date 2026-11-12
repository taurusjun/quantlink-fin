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
    IF right(current_database(), 7) <> '_shadow' THEN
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
DROP TABLE IF EXISTS indicator_archive_segment CASCADE;
DROP TABLE IF EXISTS indicator_chain_binding CASCADE;
DROP TABLE IF EXISTS indicator_chain_snapshot CASCADE;
DROP TABLE IF EXISTS indicator_warmup_artifact CASCADE;
DROP TABLE IF EXISTS indicator_value_history CASCADE;
DROP TABLE IF EXISTS indicator_latest CASCADE;
DROP TABLE IF EXISTS strategy_indicator_binding CASCADE;
DROP TABLE IF EXISTS indicator_lease CASCADE;
DROP TABLE IF EXISTS indicator_catalog_outbox CASCADE;
DROP TABLE IF EXISTS indicator_catalog_state CASCADE;
DROP TABLE IF EXISTS indicator CASCADE;
DROP TABLE IF EXISTS indicator_operator CASCADE;
-- Token sequences are intentionally NOT dropped: tokenEpoch/fencingToken
-- must keep increasing across debug resets and PITR.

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
    schema_hash     TEXT NOT NULL DEFAULT '',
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
    retired_at          TIMESTAMPTZ,

    -- JCS canonical bytes are authoritative for key/hash.
    spec_canonical      TEXT NOT NULL,

    -- Full canonical spec used for query/display projection only.
    spec_json           JSONB NOT NULL,
    spec_hash           TEXT NOT NULL,

    created_by          TEXT NOT NULL DEFAULT 'system',
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_indicator_spec_hash UNIQUE (spec_hash),
    CONSTRAINT uq_indicator_counterparty_display_key
        UNIQUE (counterparty_id, display_key),
    CONSTRAINT ck_indicator_id_format
        CHECK (indicator_id ~ '^ik1_[0-9a-hjkmnp-tv-z]{26}$')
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
    catalog_version  BIGINT NOT NULL DEFAULT 0,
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

CREATE UNIQUE INDEX uq_indicator_outbox_version
    ON indicator_catalog_outbox (counterparty_id, catalog_version);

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
    request_id       TEXT NOT NULL,
    delta_id         TEXT,
    snapshot_id      TEXT,
    catalog_epoch    TEXT NOT NULL,
    catalog_version  BIGINT NOT NULL,
    status           TEXT NOT NULL
                     CHECK (status IN ('APPLIED', 'READY', 'REJECTED')),
    applied_checksum TEXT NOT NULL DEFAULT '',
    operator_set_hash TEXT NOT NULL DEFAULT '',
    error_code       TEXT NOT NULL DEFAULT '',
    retryable        BOOLEAN NOT NULL DEFAULT FALSE,
    applied_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_indicator_catalog_ack
        UNIQUE (engine_id, request_id),
    CONSTRAINT ck_indicator_catalog_ack_target
        CHECK (delta_id IS NOT NULL OR snapshot_id IS NOT NULL)
);

CREATE INDEX idx_indicator_catalog_ack_counterparty
    ON indicator_catalog_ack (counterparty_id, catalog_version DESC);

-- ------------------------------------------------------------
-- 6. Lease / fencing
-- ------------------------------------------------------------

CREATE SEQUENCE IF NOT EXISTS indicator_lease_token_seq
    START WITH 1
    INCREMENT BY 1
    NO MAXVALUE
    CACHE 1;

CREATE SEQUENCE IF NOT EXISTS indicator_token_epoch_seq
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
    token_epoch      BIGINT NOT NULL DEFAULT 0 CHECK (token_epoch >= 0),
    fencing_token    BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    status           TEXT NOT NULL DEFAULT 'EXPIRED'
                     CHECK (status IN ('ACTIVE', 'FENCED', 'EXPIRED')),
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
    token_epoch       BIGINT NOT NULL DEFAULT 0 CHECK (token_epoch >= 0),
    fencing_token     BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    catalog_epoch     TEXT NOT NULL DEFAULT '',
    catalog_version   BIGINT NOT NULL DEFAULT 0 CHECK (catalog_version >= 0),
    key_schema_version INTEGER NOT NULL DEFAULT 1,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_indicator_latest_status
    ON indicator_latest (status, updated_at);

CREATE TABLE indicator_value_history (
    id               BIGSERIAL,
    indicator_id     TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    event_as_of      TIMESTAMPTZ NOT NULL,
    published_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    value            NUMERIC(20, 8),
    status           TEXT NOT NULL
                     CHECK (status IN ('OK', 'WARMUP', 'STALE', 'NO_DATA', 'STOPPED')),
    reason           TEXT NOT NULL DEFAULT '',
    time_source      TEXT NOT NULL DEFAULT 'LOCAL'
                     CHECK (time_source IN ('EXCHANGE', 'LOCAL', 'BAR_CLOSE')),
    seq              BIGINT NOT NULL DEFAULT 0,
    producer_id      TEXT NOT NULL DEFAULT '',
    producer_epoch   TEXT NOT NULL DEFAULT '',
    token_epoch      BIGINT NOT NULL DEFAULT 0,
    fencing_token    BIGINT NOT NULL DEFAULT 0,
    catalog_epoch    TEXT NOT NULL DEFAULT '',
    catalog_version  BIGINT NOT NULL DEFAULT 0,
    key_schema_version INTEGER NOT NULL DEFAULT 1,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id, event_as_of)
) PARTITION BY RANGE (event_as_of);

-- Debug baseline: default partition. Production can add monthly partitions
-- and detach/drop old ones via retention job.
CREATE TABLE indicator_value_history_default
    PARTITION OF indicator_value_history DEFAULT;

CREATE INDEX idx_indicator_value_history_lookup
    ON indicator_value_history (indicator_id, event_as_of DESC);

CREATE UNIQUE INDEX uq_indicator_value_history_seq
    ON indicator_value_history (indicator_id, producer_epoch, token_epoch, seq, event_as_of)
    WHERE seq > 0;

-- ------------------------------------------------------------
-- 9. Warmup artifact metadata
-- ------------------------------------------------------------

CREATE TABLE indicator_warmup_artifact (
    indicator_id      TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    operator_version  INTEGER NOT NULL,
    artifact_version  TEXT NOT NULL,
    artifact_type     TEXT NOT NULL
                      CHECK (artifact_type IN ('bars', 'state', 'series', 'ticks')),
    key_schema_version INTEGER NOT NULL DEFAULT 1,
    uri               TEXT NOT NULL,
    checksum          TEXT NOT NULL,
    signature         TEXT NOT NULL DEFAULT '',
    key_id            TEXT NOT NULL DEFAULT '',
    lookback_days     INTEGER,
    sample_count      BIGINT,
    from_ts           TIMESTAMPTZ,
    to_ts             TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (indicator_id, operator_version, artifact_type, artifact_version)
);

-- Option-chain selector is in indicator.inputs_json; the resolved contract
-- set is catalog metadata and intentionally not part of indicatorId.
CREATE TABLE indicator_chain_snapshot (
    chain_snapshot_id TEXT PRIMARY KEY,
    counterparty_id   TEXT NOT NULL,
    exchange          TEXT NOT NULL,
    underlying        TEXT NOT NULL,
    as_of             TIMESTAMPTZ NOT NULL,
    contracts_json    JSONB NOT NULL,
    checksum          TEXT NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_indicator_chain_snapshot_lookup
    ON indicator_chain_snapshot (counterparty_id, exchange, underlying, as_of DESC);

CREATE TABLE indicator_chain_binding (
    indicator_id      TEXT NOT NULL REFERENCES indicator(indicator_id) ON DELETE RESTRICT,
    chain_snapshot_id TEXT NOT NULL REFERENCES indicator_chain_snapshot(chain_snapshot_id) ON DELETE RESTRICT,
    catalog_epoch     TEXT NOT NULL,
    catalog_version   BIGINT NOT NULL,
    effective_from    TIMESTAMPTZ NOT NULL DEFAULT now(),
    effective_to      TIMESTAMPTZ,
    PRIMARY KEY (indicator_id, chain_snapshot_id, catalog_epoch, catalog_version)
);

CREATE INDEX idx_indicator_chain_binding_current
    ON indicator_chain_binding (indicator_id, effective_to);

CREATE UNIQUE INDEX uq_indicator_chain_binding_current
    ON indicator_chain_binding (indicator_id)
    WHERE effective_to IS NULL;

CREATE TABLE indicator_archive_segment (
    stream_id              INTEGER NOT NULL,
    recording_id           BIGINT NOT NULL,
    session_id             INTEGER NOT NULL,
    start_position         BIGINT NOT NULL,
    stop_position          BIGINT,
    start_ts               TIMESTAMPTZ NOT NULL,
    stop_ts                TIMESTAMPTZ,
    status                 TEXT NOT NULL DEFAULT 'ACTIVE'
                           CHECK (status IN ('ACTIVE', 'STOPPED', 'GAP')),
    previous_recording_id  BIGINT,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stream_id, recording_id)
);

CREATE INDEX idx_indicator_archive_segment_active
    ON indicator_archive_segment (stream_id, status, start_ts);

-- ------------------------------------------------------------
-- 10. Seed operator projection and catalog/lease rows
-- ------------------------------------------------------------
-- Java OperatorRegistry remains authoritative. Control plane upserts the
-- full schema/code hash at startup; these rows only prevent a fresh debug DB
-- from rejecting every CREATE with OPERATOR_NOT_FOUND.
INSERT INTO indicator_operator (code, version, schema_json, schema_hash, code_hash, status)
VALUES
    ('EMA', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('SPREAD', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('PAIR_SPREAD', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('PAIR_ZSCORE', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('OPT_ATM_IV', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('OPT_25D_RR', 1, '{}'::jsonb, '', '', 'ACTIVE'),
    ('OPT_IV_RANK', 1, '{}'::jsonb, '', '', 'ACTIVE')
ON CONFLICT (code, version) DO NOTHING;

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
    token_epoch,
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
    nextval('indicator_token_epoch_seq'),
    0,
    'EXPIRED',
    now(),
    NULL,
    now()
FROM venue_configs
ON CONFLICT (counterparty_id) DO NOTHING;

COMMIT;
