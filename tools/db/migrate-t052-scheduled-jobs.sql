CREATE TABLE IF NOT EXISTS scheduled_jobs (
    job_key           TEXT PRIMARY KEY,
    name              TEXT NOT NULL,
    job_type          TEXT NOT NULL CHECK (job_type IN ('INTERNAL','AGENT','SYSTEMD_READONLY')),
    schedule          TEXT NOT NULL,
    timezone          TEXT NOT NULL DEFAULT 'Asia/Shanghai',
    enabled           BOOLEAN NOT NULL DEFAULT TRUE,
    trading_day_only  BOOLEAN NOT NULL DEFAULT FALSE,
    timeout_seconds   INTEGER NOT NULL DEFAULT 60,
    retry_limit       INTEGER NOT NULL DEFAULT 0,
    payload_json      JSONB NOT NULL DEFAULT '{}'::jsonb,
    next_run_at       TIMESTAMPTZ,
    last_run_at       TIMESTAMPTZ,
    last_status       TEXT NOT NULL DEFAULT 'NEVER',
    last_error        TEXT NOT NULL DEFAULT '',
    updated_by        TEXT NOT NULL DEFAULT '',
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS scheduled_job_runs (
    run_id        BIGSERIAL PRIMARY KEY,
    job_key       TEXT NOT NULL REFERENCES scheduled_jobs(job_key) ON DELETE CASCADE,
    trigger_type  TEXT NOT NULL CHECK (trigger_type IN ('SCHEDULE','MANUAL','RETRY')),
    started_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ,
    status        TEXT NOT NULL DEFAULT 'RUNNING',
    message       TEXT NOT NULL DEFAULT '',
    requested_by  TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_scheduled_job_runs_job
    ON scheduled_job_runs (job_key, started_at DESC);

INSERT INTO scheduled_jobs
    (job_key, name, job_type, schedule, enabled, trading_day_only)
VALUES
    ('portfolio_snapshot', '组合账户快照', 'INTERNAL', '*/10 * * * * *', TRUE, FALSE),
    ('indicator_history', '指标日历史采集', 'INTERNAL', '0 10 15 * * MON-FRI', TRUE, TRUE),
    ('retention_cleanup', '可观测数据保留清理', 'INTERNAL', '0 30 3 * * *', TRUE, FALSE),
    ('settlement', 'CTP 日终结算', 'INTERNAL', '0 20 15 * * MON-FRI', TRUE, TRUE),
    ('ctp_close_query', 'CTP 收盘账户/持仓查询', 'AGENT', '15:00,02:30', TRUE, TRUE),
    ('fee_refresh', 'CTP 费率/保证金刷新', 'SYSTEMD_READONLY', '15:05,02:35', TRUE, TRUE)
ON CONFLICT (job_key) DO NOTHING;
