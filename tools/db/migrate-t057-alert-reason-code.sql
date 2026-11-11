-- Alert dedupe must not depend on the live values embedded in the message
-- (ageMs, prices, quantities). Store a stable reason code and key on it.
ALTER TABLE strategy_alerts ADD COLUMN IF NOT EXISTS reason_code TEXT NOT NULL DEFAULT '';

CREATE INDEX IF NOT EXISTS idx_strategy_alerts_dedupe
    ON strategy_alerts (strategy_id, instrument_id, side, reason_code, status);
