-- Pair indicators must carry the two-leg symbol ("ag2612/au2612"), not just
-- the underlying/first leg. Older copies wrote only leg1, so PAIR_SPREAD and
-- PAIR_ZSCORE could never resolve both legs and stayed STALE.
UPDATE indicator_defs d
SET symbol = c.leg1 || '/' || c.leg2
FROM strategy_pair_configs c
WHERE d.strategy_id = c.strategy_id
  AND d.indicator_type IN ('PAIR_SPREAD', 'PAIR_ZSCORE', 'PAIR_HEDGE_LATENCY')
  AND d.symbol NOT LIKE '%/%'
  AND c.leg1 IS NOT NULL
  AND c.leg2 IS NOT NULL;
