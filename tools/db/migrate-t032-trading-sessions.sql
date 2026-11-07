-- T032: session-aware closeout.
-- Replaces the single 14:57/14:59 assumption with:
--   closeout_before_end_minutes
--   aggressive_before_end_minutes
-- and an instrument day/night session table.

BEGIN;

ALTER TABLE common_config_defaults
    ADD COLUMN IF NOT EXISTS closeout_before_end_minutes INTEGER NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS aggressive_before_end_minutes INTEGER NOT NULL DEFAULT 1;

ALTER TABLE strategy_common_configs
    ADD COLUMN IF NOT EXISTS closeout_before_end_minutes INTEGER NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS aggressive_before_end_minutes INTEGER NOT NULL DEFAULT 1;

CREATE TABLE IF NOT EXISTS instrument_trading_sessions (
    instrument_id TEXT NOT NULL REFERENCES instruments(id),
    session_type  TEXT NOT NULL CHECK (session_type IN ('DAY', 'NIGHT')),
    start_time    TIME NOT NULL,
    end_time      TIME NOT NULL,
    PRIMARY KEY (instrument_id, session_type)
);

-- Day sessions. CFFEX starts at 09:30, others at 09:00.
INSERT INTO instrument_trading_sessions (instrument_id, session_type, start_time, end_time)
SELECT id, 'DAY',
       CASE WHEN exchange = 'CFFEX' THEN '09:30'::time ELSE '09:00'::time END,
       '15:00'::time
FROM instruments
ON CONFLICT (instrument_id, session_type) DO NOTHING;

-- Night sessions.
-- SHFE / INE: 21:00 - 02:30 next day.
INSERT INTO instrument_trading_sessions (instrument_id, session_type, start_time, end_time)
SELECT id, 'NIGHT', '21:00'::time, '02:30'::time
FROM instruments
WHERE exchange IN ('SHFE', 'INE')
ON CONFLICT (instrument_id, session_type) DO NOTHING;

-- DCE / CZCE / GFEX: 21:00 - 23:00.
INSERT INTO instrument_trading_sessions (instrument_id, session_type, start_time, end_time)
SELECT id, 'NIGHT', '21:00'::time, '23:00'::time
FROM instruments
WHERE exchange IN ('DCE', 'CZCE', 'GFEX')
ON CONFLICT (instrument_id, session_type) DO NOTHING;

COMMIT;
