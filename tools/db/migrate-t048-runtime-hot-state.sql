-- T-048: hot-swap visibility for in-memory strategy instances.

BEGIN;

ALTER TABLE runtime_instances
    ADD COLUMN IF NOT EXISTS loaded_version TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS pending_version TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS loaded_config_hash TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS hot_swap_at TIMESTAMPTZ;

COMMIT;
