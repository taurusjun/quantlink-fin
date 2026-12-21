-- Registers every option of one or more chains in instruments, from the CSV that
-- ChainContractsMain prints from the quote cache. The vol_reversion strategy's local
-- risk check sends only contracts the instruments table knows.
--
-- Usage (Git Bash on pc117, docs/runbooks/volrev-paper-pc117.md §2; the quote cache from panel.env):
--   QF_REDIS_HOST=... QF_REDIS_PORT=... java -cp "<runtime-runner lib>/*" \
--     com.quantlink.fin.runner.volrev.ChainContractsMain ag2702 au2702 al2702 \
--     | psql ... -f tools/db/seed-chain-options.sql
--
-- Exchange, product, multiplier and tick come from the chain's option row that
-- tools/db/seed-option-tick.sql registered: run that first for each chain. Rows that
-- exist are left as they are. Run it again after a month roll for the new chains.
\set ON_ERROR_STOP on

BEGIN;

CREATE TEMP TABLE chain_options (
    instrument_id TEXT NOT NULL,
    underlying_id TEXT NOT NULL,
    strike        NUMERIC NOT NULL,
    call_put      TEXT NOT NULL
) ON COMMIT DROP;

\copy chain_options FROM pstdin WITH (FORMAT csv, HEADER true)

DO $$
DECLARE
    missing text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM chain_options) THEN
        RAISE EXCEPTION 'no options on stdin: pipe ChainContractsMain into this script';
    END IF;
    SELECT string_agg(DISTINCT c.underlying_id, ', ') INTO missing
    FROM chain_options c
    WHERE NOT EXISTS (SELECT 1 FROM instruments i
                      WHERE lower(i.underlying_id) = lower(c.underlying_id)
                        AND i.instrument_type = 'OPTION' AND i.tick_size > 0);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'no option tick for %: run tools/db/seed-option-tick.sql first', missing;
    END IF;
END $$;

INSERT INTO instruments (id, exchange, product, instrument_type, underlying_id,
                         strike, call_put, multiplier, tick_size)
SELECT c.instrument_id, b.exchange, b.product, 'OPTION', c.underlying_id,
       c.strike, c.call_put, b.multiplier, b.tick_size
FROM chain_options c
CROSS JOIN LATERAL (
    SELECT i.exchange, i.product, i.multiplier, i.tick_size
    FROM instruments i
    WHERE lower(i.underlying_id) = lower(c.underlying_id)
      AND i.instrument_type = 'OPTION' AND i.tick_size > 0
    ORDER BY i.id
    LIMIT 1) b
ON CONFLICT (id) DO NOTHING;

-- per chain: options listed in the quote cache, and options the instruments table now holds
SELECT c.underlying_id, count(*) AS listed,
       (SELECT count(*) FROM instruments i
        WHERE lower(i.underlying_id) = lower(c.underlying_id) AND i.instrument_type = 'OPTION') AS registered
FROM chain_options c
GROUP BY c.underlying_id
ORDER BY c.underlying_id;

COMMIT;
