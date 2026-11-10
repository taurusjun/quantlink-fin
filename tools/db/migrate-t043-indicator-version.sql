-- Indicator definition versioning and values tagged with the active version.
ALTER TABLE indicator_defs ADD COLUMN IF NOT EXISTS version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE indicator_values ADD COLUMN IF NOT EXISTS version INTEGER NOT NULL DEFAULT 1;

CREATE TABLE IF NOT EXISTS indicator_versions (
    indicator_id      TEXT NOT NULL REFERENCES indicator_defs(id) ON DELETE CASCADE,
    version           INTEGER NOT NULL,
    name              TEXT NOT NULL,
    indicator_type    TEXT NOT NULL,
    symbol            TEXT NOT NULL,
    strategy_id       TEXT,
    timeframe         TEXT NOT NULL,
    params_json       JSONB NOT NULL DEFAULT '{}'::jsonb,
    unit              TEXT NOT NULL DEFAULT '',
    color             TEXT NOT NULL DEFAULT '',
    warning_threshold NUMERIC(20, 6),
    critical_threshold NUMERIC(20, 6),
    enabled           BOOLEAN NOT NULL DEFAULT TRUE,
    archived_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    archived_by       TEXT NOT NULL DEFAULT 'system',
    PRIMARY KEY (indicator_id, version)
);
