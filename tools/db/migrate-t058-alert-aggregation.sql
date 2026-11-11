-- Alert aggregation: one row per fingerprint while unacknowledged.
-- reason_code (t057) already survives message value changes; the fingerprint
-- adds strategy/instrument/side and the counters support "xN since first seen".
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS fingerprint TEXT NOT NULL DEFAULT '';
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS severity TEXT NOT NULL DEFAULT 'P1';
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS occurrence_count INTEGER NOT NULL DEFAULT 1;
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS last_seen TIMESTAMPTZ NOT NULL DEFAULT now();

UPDATE strategy_alerts
SET fingerprint = COALESCE(NULLIF(reason_code, ''), LEFT(reason, 120))
    || '|' || strategy_id || '|' || instrument_id || '|' || side
WHERE fingerprint = '';

CREATE INDEX IF NOT EXISTS idx_strategy_alerts_fingerprint
    ON strategy_alerts (fingerprint, status, last_seen DESC);
