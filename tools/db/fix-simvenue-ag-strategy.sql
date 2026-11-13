-- Repair TEST-STRAT-PAIR-01: SimVenue only publishes ag2612/ag2706.
BEGIN;
INSERT INTO instruments
  (id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
   multiplier, tick_size, lot_size)
VALUES
  ('ag2612', 'SHFE', 'ag', 'FUTURE', NULL, 202612, NULL, NULL, 15, 1, 1),
  ('ag2706', 'SHFE', 'ag', 'FUTURE', NULL, 202706, NULL, NULL, 15, 1, 1)
ON CONFLICT (id) DO NOTHING;

UPDATE strategies
SET config_json = jsonb_set(config_json, '{leg2}', '"ag2706"')
WHERE id = 'TEST-STRAT-PAIR-01';

INSERT INTO strategy_pair_configs
  (strategy_id, leg1, leg2, price_ratio, tick_size, alpha, avg_spread_away,
   entry_spread, exit_spread, remove_spread, max_pair_position,
   hedge_timeout_millis, cooldown_millis)
VALUES
  ('TEST-STRAT-PAIR-01', 'ag2612', 'ag2706', 1, 1, 0.0000240672, 100,
   5, 2, 3, 1, 60000, 60000)
ON CONFLICT (strategy_id) DO UPDATE SET
  leg1=EXCLUDED.leg1, leg2=EXCLUDED.leg2, price_ratio=EXCLUDED.price_ratio,
  tick_size=EXCLUDED.tick_size, updated_at=now();
COMMIT;
