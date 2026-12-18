-- t065: instruments.tick_size has no default and must be positive.
--
-- The old DEFAULT 0.01 gave every row inserted without a tick a guessed one,
-- which no consumer can tell from a real value: order rounding and the option
-- panel's band floor (one option tick of premium) would both silently use it.
-- Rows already inserted that way keep 0.01; check option rows against the
-- exchange's tick before relying on the panel's band:
--   select product, tick_size, count(*) from instruments
--   where instrument_type = 'OPTION' group by 1, 2 order by 1;

ALTER TABLE instruments ALTER COLUMN tick_size DROP DEFAULT;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'instruments_tick_size_positive') THEN
        ALTER TABLE instruments ADD CONSTRAINT instruments_tick_size_positive CHECK (tick_size > 0);
    END IF;
END $$;
