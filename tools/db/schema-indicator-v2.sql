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
DROP TABLE IF EXISTS indicator_archive_ref CASCADE;
DROP TABLE IF EXISTS indicator_archive_gap CASCADE;
DROP TABLE IF EXISTS indicator_archive_segment CASCADE;
DROP TABLE IF EXISTS indicator_chain_binding CASCADE;
DROP TABLE IF EXISTS indicator_chain_snapshot CASCADE;
DROP TABLE IF EXISTS indicator_warmup_artifact CASCADE;
DROP TABLE IF EXISTS indicator_value_history_seq CASCADE;
DROP TABLE IF EXISTS indicator_history_partition_audit CASCADE;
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
    schema_hash     TEXT NOT NULL,
    code_hash       TEXT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'ACTIVE'
                    CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (code, version),
    CONSTRAINT ck_indicator_operator_schema_hash
        CHECK (schema_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_indicator_operator_code_hash
        CHECK (code_hash ~ '^[0-9a-f]{64}$')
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
        CHECK (indicator_id ~ '^ik1_[0-9a-hjkmnp-tv-z]{26}$'),
    CONSTRAINT fk_indicator_operator
        FOREIGN KEY (operator_code, operator_version)
        REFERENCES indicator_operator (code, version) ON DELETE RESTRICT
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
    token_epoch_bumped_for TEXT NOT NULL DEFAULT '',
    restore_generation BIGINT NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE indicator_catalog_outbox (
    id               BIGSERIAL PRIMARY KEY,
    counterparty_id  TEXT NOT NULL,
    catalog_epoch    TEXT NOT NULL,
    catalog_version  BIGINT NOT NULL CHECK (catalog_version > 0),
    event_type       TEXT NOT NULL
                     CHECK (event_type IN ('SNAPSHOT', 'DELTA')),
    event_count      INTEGER NOT NULL DEFAULT 0 CHECK (event_count >= 0),
    checksum         TEXT NOT NULL
                     CHECK (checksum ~ '^[0-9a-f]{64}$'),
    operator_set_hash TEXT NOT NULL
                     CHECK (operator_set_hash ~ '^[0-9a-f]{64}$'),
    payload_json     JSONB NOT NULL,
    payload_jcs      BYTEA NOT NULL,
    payload_sha256   TEXT NOT NULL
                     CHECK (payload_sha256 ~ '^[0-9a-f]{64}$'),
    status           TEXT NOT NULL DEFAULT 'PENDING'
                     CHECK (status IN ('PENDING', 'PUBLISHED', 'APPLIED', 'FAILED')),
    attempts         INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_retry_at    TIMESTAMPTZ,
    publish_lease_until TIMESTAMPTZ,
    last_error       TEXT NOT NULL DEFAULT '',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at     TIMESTAMPTZ,
    applied_at       TIMESTAMPTZ,
    CONSTRAINT ck_indicator_outbox_published_lease
        CHECK (status <> 'PUBLISHED' OR publish_lease_until IS NOT NULL)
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
    replay_stream_id        INTEGER NOT NULL
                            CHECK (replay_stream_id BETWEEN 9001 AND 9999),
    replay_channel          TEXT NOT NULL DEFAULT 'aeron:ipc',
    replay_epoch            BIGINT NOT NULL CHECK (replay_epoch > 0),
    replay_session_id       TEXT NOT NULL DEFAULT '',
    replay_state            TEXT NOT NULL DEFAULT 'ALLOCATED'
                            CHECK (replay_state IN ('ALLOCATED', 'ACTIVE',
                                                    'DRAINING', 'RECLAIMABLE')),
    replay_allocated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    replay_released_at      TIMESTAMPTZ,
    status                  TEXT NOT NULL DEFAULT 'STOPPED'
                            CHECK (status IN ('STARTING', 'ACTIVE', 'STOPPED', 'FAILED')),
    applied_catalog_epoch   TEXT,
    applied_catalog_version BIGINT NOT NULL DEFAULT 0,
    applied_checksum        TEXT NOT NULL DEFAULT '',
    last_heartbeat          TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_indicator_engine_replay_epoch
        UNIQUE (replay_stream_id, replay_epoch)
);

CREATE UNIQUE INDEX uq_indicator_engine_replay_stream_active
    ON indicator_engine (replay_stream_id)
    WHERE replay_state <> 'RECLAIMABLE';

CREATE UNIQUE INDEX uq_indicator_engine_replay_session
    ON indicator_engine (replay_session_id)
    WHERE replay_session_id <> '';

CREATE TABLE indicator_catalog_ack (
    id               BIGSERIAL PRIMARY KEY,
    engine_id        TEXT NOT NULL,
    counterparty_id  TEXT NOT NULL,
    request_id       TEXT NOT NULL,
    target_type      TEXT NOT NULL
                     CHECK (target_type IN ('DELTA', 'SNAPSHOT')),
    delta_id         BIGINT REFERENCES indicator_catalog_outbox(id) ON DELETE RESTRICT,
    snapshot_id      TEXT,
    catalog_epoch    TEXT NOT NULL,
    catalog_version  BIGINT NOT NULL,
    status           TEXT NOT NULL
                     CHECK (status IN ('APPLIED', 'READY',
                                       'REJECTED_RETRYABLE', 'REJECTED_FINAL')),
    status_rank      SMALLINT GENERATED ALWAYS AS (
                       CASE status
                         WHEN 'REJECTED_RETRYABLE' THEN 1
                         WHEN 'APPLIED' THEN 2
                         WHEN 'READY' THEN 3
                         WHEN 'REJECTED_FINAL' THEN 4
                       END) STORED,
    applied_checksum TEXT NOT NULL DEFAULT ''
                     CHECK (applied_checksum = '' OR applied_checksum ~ '^[0-9a-f]{64}$'),
    operator_set_hash TEXT NOT NULL DEFAULT ''
                     CHECK (status LIKE 'REJECTED%' OR operator_set_hash ~ '^[0-9a-f]{64}$'),
    error_code       TEXT NOT NULL DEFAULT '',
    error_detail     TEXT NOT NULL DEFAULT '',
    applied_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_indicator_catalog_ack
        UNIQUE (engine_id, request_id),
    CONSTRAINT ck_indicator_catalog_ack_target
        CHECK (
            (target_type = 'DELTA' AND delta_id IS NOT NULL AND snapshot_id IS NULL)
            OR
            (target_type = 'SNAPSHOT' AND snapshot_id IS NOT NULL AND delta_id IS NULL)
        ),
    CONSTRAINT ck_indicator_catalog_ack_rejected_error
        CHECK (status NOT LIKE 'REJECTED%' OR error_code <> '')
);

CREATE INDEX idx_indicator_catalog_ack_counterparty
    ON indicator_catalog_ack (counterparty_id, catalog_version DESC);

-- Same requestId may be retried; status must never move backwards and
-- REJECTED_FINAL is terminal. The target is immutable.
CREATE OR REPLACE FUNCTION indicator_catalog_ack_guard()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_new_rank SMALLINT;
BEGIN
    v_new_rank := CASE NEW.status
        WHEN 'REJECTED_RETRYABLE' THEN 1
        WHEN 'APPLIED' THEN 2
        WHEN 'READY' THEN 3
        WHEN 'REJECTED_FINAL' THEN 4
    END;

    IF OLD.status = 'REJECTED_FINAL' AND NEW.status <> 'REJECTED_FINAL' THEN
        RAISE EXCEPTION 'REJECTED_FINAL is terminal for request %', OLD.request_id;
    END IF;
    IF v_new_rank < OLD.status_rank THEN
        RAISE EXCEPTION 'ACK status cannot move backwards: % -> %',
            OLD.status, NEW.status;
    END IF;
    IF NEW.engine_id <> OLD.engine_id
       OR NEW.request_id <> OLD.request_id
       OR NEW.target_type <> OLD.target_type
       OR NEW.delta_id IS DISTINCT FROM OLD.delta_id
       OR NEW.snapshot_id IS DISTINCT FROM OLD.snapshot_id
       OR NEW.catalog_epoch <> OLD.catalog_epoch
       OR NEW.catalog_version <> OLD.catalog_version THEN
        RAISE EXCEPTION 'ACK target is immutable for request %', OLD.request_id;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_indicator_catalog_ack_guard
    BEFORE UPDATE ON indicator_catalog_ack
    FOR EACH ROW EXECUTE FUNCTION indicator_catalog_ack_guard();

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
                      CHECK (status IN ('OK', 'WARMUP', 'STALE', 'NO_DATA',
                                        'PRODUCER_LOST', 'STOPPED')),
    reason            TEXT NOT NULL DEFAULT '',
    source            TEXT NOT NULL DEFAULT 'PRODUCER'
                      CHECK (source IN ('PRODUCER', 'CONTROL')),
    status_rank       SMALLINT GENERATED ALWAYS AS (
                        CASE status
                          WHEN 'OK' THEN 1
                          WHEN 'WARMUP' THEN 2
                          WHEN 'STALE' THEN 3
                          WHEN 'NO_DATA' THEN 4
                          WHEN 'PRODUCER_LOST' THEN 5
                          WHEN 'STOPPED' THEN 6
                        END) STORED,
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
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_indicator_latest_source_status
        CHECK ((source = 'CONTROL') = (status IN ('PRODUCER_LOST', 'STOPPED')))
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
                     CHECK (status IN ('OK', 'WARMUP', 'STALE', 'NO_DATA',
                                       'PRODUCER_LOST', 'STOPPED')),
    reason           TEXT NOT NULL DEFAULT '',
    source           TEXT NOT NULL DEFAULT 'PRODUCER'
                     CHECK (source IN ('PRODUCER', 'CONTROL')),
    status_rank      SMALLINT GENERATED ALWAYS AS (
                       CASE status
                         WHEN 'OK' THEN 1
                         WHEN 'WARMUP' THEN 2
                         WHEN 'STALE' THEN 3
                         WHEN 'NO_DATA' THEN 4
                         WHEN 'PRODUCER_LOST' THEN 5
                         WHEN 'STOPPED' THEN 6
                       END) STORED,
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
    PRIMARY KEY (id, event_as_of),
    CONSTRAINT ck_indicator_value_history_source_status
        CHECK ((source = 'CONTROL') = (status IN ('PRODUCER_LOST', 'STOPPED')))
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

-- A partitioned unique index must include event_as_of, so it cannot enforce
-- global (indicator, producer_epoch, token_epoch, seq) uniqueness. Producers
-- insert this non-partitioned row in the same transaction as history.
CREATE TABLE indicator_value_history_seq (
    indicator_id     TEXT NOT NULL,
    producer_epoch   TEXT NOT NULL,
    token_epoch      BIGINT NOT NULL,
    seq              BIGINT NOT NULL CHECK (seq > 0),
    event_as_of      TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (indicator_id, producer_epoch, token_epoch, seq)
);

CREATE TABLE indicator_history_partition_audit (
    id               BIGSERIAL PRIMARY KEY,
    partition_name   TEXT NOT NULL,
    row_count        BIGINT NOT NULL,
    min_event_as_of  TIMESTAMPTZ,
    max_event_as_of  TIMESTAMPTZ,
    cutoff           DATE NOT NULL,
    dropped_by       TEXT NOT NULL DEFAULT current_user,
    dropped_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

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
                           CHECK (status IN ('ACTIVE', 'STOPPED')),
    previous_recording_id  BIGINT,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (stream_id, recording_id),
    CONSTRAINT ck_indicator_archive_segment_stop
        CHECK ((status = 'STOPPED') = (stop_position IS NOT NULL AND stop_ts IS NOT NULL))
);

CREATE INDEX idx_indicator_archive_segment_active
    ON indicator_archive_segment (stream_id, status, start_ts);

CREATE UNIQUE INDEX uq_indicator_archive_segment_one_active
    ON indicator_archive_segment (stream_id)
    WHERE status = 'ACTIVE';

-- A gap may not have a recording at all, so it cannot use recording_id as
-- its identity. Segment rows describe actual recordings; this table describes
-- the holes between them.
CREATE TABLE indicator_archive_gap (
    gap_id               BIGSERIAL PRIMARY KEY,
    stream_id            INTEGER NOT NULL,
    session_id           INTEGER NOT NULL,
    previous_recording_id BIGINT,
    next_recording_id    BIGINT,
    gap_start_position   BIGINT NOT NULL,
    gap_end_position     BIGINT NOT NULL,
    detected_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    status               TEXT NOT NULL DEFAULT 'OPEN'
                         CHECK (status IN ('OPEN', 'CLOSED')),
    reason               TEXT NOT NULL DEFAULT '',
    closed_at            TIMESTAMPTZ,
    CONSTRAINT ck_indicator_archive_gap_range
        CHECK (gap_end_position > gap_start_position),
    CONSTRAINT ck_indicator_archive_gap_closed
        CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL)),
    CONSTRAINT uq_indicator_archive_gap
        UNIQUE (stream_id, session_id, gap_start_position, gap_end_position)
);

CREATE INDEX idx_indicator_archive_gap_open
    ON indicator_archive_gap (stream_id, status, detected_at);

-- Recording references that retention must protect.
CREATE TABLE indicator_archive_ref (
    recording_id     BIGINT NOT NULL,
    ref_type         TEXT NOT NULL
                     CHECK (ref_type IN ('WARMUP', 'SNAPSHOT', 'APPLY_CUT', 'MANUAL')),
    ref_id           TEXT NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (recording_id, ref_type, ref_id)
);

-- ------------------------------------------------------------
-- 10. Seed catalog/lease rows
-- ------------------------------------------------------------
-- No operator seed is inserted here. indicator_operator requires real
-- SHA-256 schema_hash/code_hash; the control plane upserts them from
-- OperatorRegistry before accepting catalog CREATE. An empty debug DB
-- therefore rejects catalog writes until operator registration runs.
-- This is intentional: empty hashes must never become ACTIVE.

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
