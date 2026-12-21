-- Registers one SHFE/INE option chain in instruments: an option row with the
-- option price tick, and the chain's futures row if it is missing.
--
-- The option panel reads a chain's tick from instruments.tick_size of that
-- chain's OPTION rows (the minimum). One row with a really listed strike is
-- enough; the panel does not need every strike here. The vol_reversion strategy
-- also reads the futures row (exchange, product, multiplier); an existing futures
-- row is left as it is.
--
-- Usage (psql):
--   psql ... -v chain=ag2702 -v strike=11000 -f tools/db/seed-option-tick.sql
--
-- strike must be a strike actually listed for the chain (read it off the panel
-- page or the quote feed): the row is a real contract, not a placeholder.
--
-- Ticks: exchange contract rules, cross-checked in the research repo
-- (option_market_making_bt backtest/data.py _OPT_TICK) against the smallest
-- positive day-to-day change of wind_option_eod closes. Products not listed
-- here stop the script instead of guessing.
\set ON_ERROR_STOP on

WITH spec(product, exchange, tick, multiplier, futures_tick) AS (VALUES
    ('ag', 'SHFE', 0.5, 15, 1.0),
    ('au', 'SHFE', 0.02, 1000, 0.02),
    ('al', 'SHFE', 0.5, 5, 5.0),
    ('cu', 'SHFE', 2.0, 5, 10.0),
    ('zn', 'SHFE', 1.0, 5, 5.0),
    ('ni', 'SHFE', 0.5, 1, 10.0),
    ('ru', 'SHFE', 0.5, 10, 5.0),
    ('rb', 'SHFE', 0.5, 10, 1.0),
    ('sc', 'INE', 0.05, 1000, 0.1)),
chain AS (
    SELECT lower(:'chain') AS id,
           substring(lower(:'chain') FROM '^([a-z]+)\d{3,4}$') AS product,
           (:'strike')::numeric AS strike),
row AS (
    SELECT c.id || 'C' || trim(to_char(c.strike, 'FM999999990.######'), '.') AS id,
           s.exchange, s.product, c.id AS underlying_id, c.strike, s.tick, s.multiplier
    FROM chain c JOIN spec s ON s.product = c.product
    WHERE c.strike > 0),
futures AS (
    INSERT INTO instruments (id, exchange, product, instrument_type, multiplier, tick_size)
    SELECT c.id, s.exchange, s.product, 'FUTURE', s.multiplier, s.futures_tick
    FROM chain c JOIN spec s ON s.product = c.product
    WHERE c.strike > 0
    ON CONFLICT (id) DO NOTHING
    RETURNING id)
INSERT INTO instruments (id, exchange, product, instrument_type, underlying_id,
                         strike, call_put, multiplier, tick_size)
SELECT id, exchange, product, 'OPTION', underlying_id, strike, 'C', multiplier, tick
FROM row
ON CONFLICT (id) DO UPDATE SET tick_size = EXCLUDED.tick_size
RETURNING id, underlying_id, tick_size;

-- zero rows above means the chain's product is not in the table or strike <= 0
SELECT count(*) > 0 AS has_tick
FROM instruments
WHERE instrument_type = 'OPTION' AND lower(underlying_id) = lower(:'chain') AND tick_size > 0
\gset
\if :has_tick
\else
DO $$ BEGIN
    RAISE EXCEPTION 'no option tick registered: product not in this script, or strike <= 0';
END $$;
\endif
