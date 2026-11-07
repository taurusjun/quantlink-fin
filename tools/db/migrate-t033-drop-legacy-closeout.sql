-- T033: remove legacy absolute closeout columns.
-- Session-aware closeout uses closeout_before_end_minutes /
-- aggressive_before_end_minutes instead.

BEGIN;

ALTER TABLE common_config_defaults
    DROP COLUMN IF EXISTS closeout_time,
    DROP COLUMN IF EXISTS aggressive_flat_time;

ALTER TABLE strategy_common_configs
    DROP COLUMN IF EXISTS closeout_time,
    DROP COLUMN IF EXISTS aggressive_flat_time;

COMMIT;
