-- T-030 indicator definitions consumed by IndicatorEngine.
-- The engine writes these IDs directly; without definitions the values were
-- silently dropped and every cockpit card stayed empty.

INSERT INTO indicator_defs
    (id, name, indicator_type, symbol, strategy_id, timeframe, params_json, unit, color,
     warning_threshold, critical_threshold, enabled)
VALUES
    ('spread_au', 'au2612 买卖价差', 'SPREAD', 'au2612', NULL, '1m', '{}', 'tick', '#f5a623', 3, 6, TRUE),
    ('fut_ema_au', 'au2612 EMA 差', 'EMA', 'au2612', NULL, '1m', '{}', '元', '#4caf50', NULL, NULL, TRUE),
    ('iv_atm_au', 'au2612 平值 IV', 'OPT_ATM_IV', 'au2612', NULL, '1m', '{}', '%', '#7e57c2', 35, 50, TRUE),
    ('iv_rank_au', 'au2612 IV Rank', 'OPT_IV_RANK', 'au2612', NULL, '1m', '{}', '0-100', '#26a69a', 70, 90, TRUE),
    ('rr25_au', 'au2612 25Δ 风险逆转', 'OPT_25D_RR', 'au2612', NULL, '1m', '{}', 'vol pt', '#ef5350', NULL, NULL, TRUE),
    ('delta_pf', '组合 Delta', 'DELTA', 'PORTFOLIO', NULL, '1m', '{}', '元', '#42a5f5', 200, 400, TRUE),
    ('vega_pf', '组合 Vega', 'VEGA', 'PORTFOLIO', NULL, '1m', '{}', '元/vol', '#ab47bc', 5000, 10000, TRUE)
ON CONFLICT (id) DO UPDATE SET
    enabled = TRUE,
    updated_at = now();

-- Pair indicators must follow the current two legs, including after an edit.
UPDATE indicator_defs d
SET symbol = c.leg1 || '/' || c.leg2,
    updated_at = now()
FROM strategy_pair_configs c
WHERE d.strategy_id = c.strategy_id
  AND d.indicator_type LIKE 'PAIR_%';
