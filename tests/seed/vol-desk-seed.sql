-- Volatility desk (T-062) seed for the shadow database.
-- All data is TEST_ONLY. Never load into non-shadow databases.
--
-- Provides what the desk needs to run against SimVenue:
--   * AG / CU / AL futures and option chains for expiries 2702 and 2703
--   * one carry_vol strategy per product, bound to the SimVenue agent/ORS,
--     deployed but INACTIVE (activate from the strategy center to start it)
--   * IV sample history and bands for every monitored expiry except CU 2702,
--     which deliberately has no band so the "禁开仓" path is visible

BEGIN;

INSERT INTO instruments
    (id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
     multiplier, tick_size, lot_size)
VALUES
    ('ag2702', 'SHFE', 'ag', 'FUTURE', NULL, 202702, NULL, NULL, 15, 1, 1),
    ('ag2703', 'SHFE', 'ag', 'FUTURE', NULL, 202703, NULL, NULL, 15, 1, 1),
    ('cu2702', 'SHFE', 'cu', 'FUTURE', NULL, 202702, NULL, NULL, 5, 10, 1),
    ('cu2703', 'SHFE', 'cu', 'FUTURE', NULL, 202703, NULL, NULL, 5, 10, 1),
    ('al2702', 'SHFE', 'al', 'FUTURE', NULL, 202702, NULL, NULL, 20, 5, 1)
ON CONFLICT (id) DO NOTHING;

-- Option chains: instrument id = underlying + C/P + strike (e.g. ag2702C14000).
INSERT INTO instruments
    (id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
     multiplier, tick_size, lot_size)
SELECT concat(u.product, e.expiry, cp.call_put, g.strike),
       'SHFE', u.product, 'OPTION', concat(u.product, e.expiry), e.expiry::integer,
       g.strike, cp.call_put, u.multiplier, u.option_tick, 1
FROM (VALUES
    ('ag', 15, 0.5, 12000, 16000, 500),
    ('cu', 5, 5, 70000, 86000, 2000),
    ('al', 20, 1, 18000, 23000, 500)
) AS u(product, multiplier, option_tick, low, high, step)
CROSS JOIN (VALUES ('2702'), ('2703')) AS e(expiry)
CROSS JOIN LATERAL generate_series(u.low, u.high, u.step) AS g(strike)
CROSS JOIN (VALUES ('C'), ('P')) AS cp(call_put)
WHERE NOT (u.product = 'al' AND e.expiry = '2703')
ON CONFLICT (id) DO NOTHING;

INSERT INTO strategies
    (id, name, strategy_type, status, version, config_json, strategy_status,
     deployment_status, bound_agent_id, bound_counterparty_id, bound_account_id,
     bound_ors_id, current_version)
VALUES
    ('CARRY-AG-01', 'AG 白银波动率', 'carry_vol', 'DRAFT', 'v1',
     '{"displayName":"AG 白银波动率","underlying":"ag2702","carry":{"product":"AG","productName":"白银","rate":0.02,"autoQuote":false,"quoteQty":1,"maxPositionPerContract":5,"expiries":[{"expiry":2702,"underlyingId":"ag2702","pivotShiftVolPt":0,"contracts":{}},{"expiry":2703,"underlyingId":"ag2703","pivotShiftVolPt":0,"contracts":{}}]}}',
     'DRAFT', 'BOUND', 'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001',
     'ors-simvenue-001', 'v1'),
    ('CARRY-CU-01', 'CU 铜波动率', 'carry_vol', 'DRAFT', 'v1',
     '{"displayName":"CU 铜波动率","underlying":"cu2702","carry":{"product":"CU","productName":"铜","rate":0.02,"autoQuote":false,"quoteQty":1,"maxPositionPerContract":5,"expiries":[{"expiry":2702,"underlyingId":"cu2702","pivotShiftVolPt":0,"contracts":{}},{"expiry":2703,"underlyingId":"cu2703","pivotShiftVolPt":0,"contracts":{}}]}}',
     'DRAFT', 'BOUND', 'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001',
     'ors-simvenue-001', 'v1'),
    ('CARRY-AL-01', 'AL 铝波动率', 'carry_vol', 'DRAFT', 'v1',
     '{"displayName":"AL 铝波动率","underlying":"al2702","carry":{"product":"AL","productName":"铝","rate":0.02,"autoQuote":false,"quoteQty":1,"maxPositionPerContract":5,"expiries":[{"expiry":2702,"underlyingId":"al2702","pivotShiftVolPt":0,"contracts":{}}]}}',
     'DRAFT', 'BOUND', 'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001',
     'ors-simvenue-001', 'v1')
ON CONFLICT (id) DO NOTHING;

-- The version snapshot is the effective config; keep it in step with the base row.
INSERT INTO strategy_versions (strategy_id, version, config_json, parent_version, created_by, change_note)
SELECT s.id, 'v1', s.config_json::text::jsonb, NULL, 'seed', 'initial version'
FROM strategies s
WHERE s.id IN ('CARRY-AG-01', 'CARRY-CU-01', 'CARRY-AL-01')
ON CONFLICT (strategy_id, version) DO NOTHING;

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
VALUES
    (md5('CARRY-AG-01')::uuid, 'STRATEGY', 'SIMVENUE-001', 'SIMVENUE', 'CARRY-AG-01'),
    (md5('CARRY-CU-01')::uuid, 'STRATEGY', 'SIMVENUE-001', 'SIMVENUE', 'CARRY-CU-01'),
    (md5('CARRY-AL-01')::uuid, 'STRATEGY', 'SIMVENUE-001', 'SIMVENUE', 'CARRY-AL-01')
ON CONFLICT DO NOTHING;

INSERT INTO agent_strategy_bindings
    (agent_id, ors_id, strategy_id, strategy_version, status, process_key)
SELECT 'agent-simvenue-01', 'ors-simvenue-001', s.id, 'v1', 'ACTIVE',
       'runtime-agent:agent-simvenue-01'
FROM strategies s
WHERE s.id IN ('CARRY-AG-01', 'CARRY-CU-01', 'CARRY-AL-01')
ON CONFLICT DO NOTHING;

-- Deployed but not activated: the runner starts once the deployment is activated.
INSERT INTO strategy_deployments
    (strategy_id, strategy_version, config_hash, target_agent_id, account_id,
     desired_state, actual_state, status, requested_by, target_ors_id)
SELECT s.id, 'v1', 'seed', 'agent-simvenue-01', 'SIMVENUE-001',
       'STOPPED', 'STOPPED', 'INACTIVE', 'seed', 'ors-simvenue-001'
FROM strategies s
WHERE s.id IN ('CARRY-AG-01', 'CARRY-CU-01', 'CARRY-AL-01')
ON CONFLICT (strategy_id, account_id) DO NOTHING;

-- Manual tickets need account limits; zero means no cap.
INSERT INTO account_risk_limits (account_id, max_open_orders, max_traded_qty, max_gross_position, max_notional, max_daily_loss)
VALUES ('SIMVENUE-001', 50, 0, 0, 0, 0)
ON CONFLICT (account_id) DO NOTHING;

-- Simulated option margin: 12% of notional by money, no volume ratio. The seed
-- strategy versions trade options, and the manual-order path refuses an
-- instrument without a margin row.
INSERT INTO instrument_margins
    (account_id, instrument_id, exchange, hedge_flag,
     long_margin_ratio_by_money, long_margin_ratio_by_volume,
     short_margin_ratio_by_money, short_margin_ratio_by_volume, is_relative)
SELECT 'SIMVENUE-001', i.id, i.exchange, 'SPECULATION', 0.12, 0, 0.12, 0, TRUE
FROM instruments i
WHERE i.instrument_type = 'OPTION'
  AND i.product IN ('ag', 'cu', 'al')
ON CONFLICT (account_id, instrument_id, hedge_flag) DO NOTHING;

-- Twelve days of intraday ATM IV samples. CU 2702 is left out on purpose.
INSERT INTO carry_iv_samples
    (strategy_id, expiry, trade_date, product, atm_vol_sum, atm_vol_min, atm_vol_max,
     skew_sum, sample_count, last_sample_at)
SELECT s.strategy_id, s.expiry, CURRENT_DATE - n.n, s.product,
       (s.base_vol + 0.012 * sin(n.n + s.phase)) * 240,
       (s.base_vol + 0.012 * sin(n.n + s.phase)) - 0.004,
       (s.base_vol + 0.012 * sin(n.n + s.phase)) + 0.004,
       -0.10 * 240, 240,
       (CURRENT_DATE - n.n)::timestamp + time '14:30'
FROM (VALUES
    ('CARRY-AG-01', 2702, 'AG', 0.255, 0.0),
    ('CARRY-AG-01', 2703, 'AG', 0.262, 1.3),
    ('CARRY-CU-01', 2703, 'CU', 0.190, 0.7),
    ('CARRY-AL-01', 2702, 'AL', 0.210, 2.1)
) AS s(strategy_id, expiry, product, base_vol, phase)
CROSS JOIN generate_series(0, 11) AS n(n)
ON CONFLICT (strategy_id, expiry, trade_date) DO NOTHING;

-- Bands are normally produced by CarryBandTask; seed them so the desk is
-- usable before the task's first run.
INSERT INTO carry_vol_bands
    (product, expiry, as_of, half_width_vol_pt, wing_half_width_vol_pt, low_vol, high_vol, sample_days)
VALUES
    ('AG', 2702, CURRENT_DATE, 1.20, 1.90, 0.243, 0.267, 12),
    ('AG', 2703, CURRENT_DATE, 1.40, 2.20, 0.250, 0.274, 12),
    ('CU', 2703, CURRENT_DATE, 1.60, 2.50, 0.178, 0.202, 12),
    ('AL', 2702, CURRENT_DATE, 1.30, 2.10, 0.198, 0.222, 12)
ON CONFLICT (product, expiry) DO NOTHING;

COMMIT;
