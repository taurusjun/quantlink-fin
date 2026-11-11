-- T058: keep the strategy version/deployment that produced daily_init.
ALTER TABLE strategy_daily_state
    ADD COLUMN IF NOT EXISTS strategy_version TEXT NOT NULL DEFAULT 'v0.1.0',
    ADD COLUMN IF NOT EXISTS deployment_id BIGINT,
    ADD COLUMN IF NOT EXISTS deployment_generation BIGINT,
    ADD COLUMN IF NOT EXISTS config_hash TEXT;
