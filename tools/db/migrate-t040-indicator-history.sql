-- Daily close IV history for cold-start IV Rank.
CREATE TABLE IF NOT EXISTS indicator_daily_history (
    indicator_id  TEXT NOT NULL REFERENCES indicator_defs(id) ON DELETE CASCADE,
    trading_day   DATE NOT NULL,
    value         NUMERIC(20,6) NOT NULL,
    source        TEXT NOT NULL DEFAULT 'INDICATOR_ENGINE',
    as_of         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (indicator_id, trading_day)
);
