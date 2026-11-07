-- Shadow DB seed for UI/API/integration tests.
-- All data is TEST_ONLY. Never load into non-shadow databases.

INSERT INTO users (username, password_hash, role)
VALUES
    ('test_admin',  '$2y$10$0Jd8t1BHzHr3LkLc/lmS0uB4zlzFANb3axbodRQ8DtyA.QpW9iH1S', 'admin'),
    ('test_trader', '$2y$10$WJ6PzLhQ7NiyvogM7wOXzegnvpyy3CrjFZAFbbvprq9dw42M5fvk2', 'trader'),
    ('test_risk',   '$2y$10$yBe1RIkg8UuXszHqTI8RQeDy2vnfAgSeizMV.G7vU8fzGkTDXOVr.', 'risk'),
    ('test_viewer', '$2y$10$8fLOHqE9zd84sEYdT84yFuXjBi./LZM4Rva97NXUqaRCfIluvTUJW', 'viewer')
ON CONFLICT (username) DO UPDATE
SET password_hash = EXCLUDED.password_hash, role = EXCLUDED.role, active = TRUE;

INSERT INTO accounts (id, name, broker, balance, available, margin, account_type)
VALUES
    ('TEST-001', 'SimNow 测试账户', 'SIMNOW', 1000000, 800000, 200000, 'TRADING'),
    ('SIMLOCAL-001', 'SimLocal 模拟账户', 'SIMLOCAL', 1000000, 800000, 200000, 'TRADING'),
    ('TEST-002', '测试夹具-2（非管理）', 'SIM', 500000, 450000, 50000, 'FIXTURE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO instruments
    (id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
     multiplier, tick_size, lot_size)
VALUES
    ('au2612', 'SHFE', 'au', 'FUTURE', NULL, 202612, NULL, NULL, 1000, 0.02, 1),
    ('au2612C900', 'SHFE', 'au', 'OPTION', 'au2612', 202612, 900, 'C', 1000, 0.02, 1),
    ('au2612P900', 'SHFE', 'au', 'OPTION', 'au2612', 202612, 900, 'P', 1000, 0.02, 1),
    ('au2612C920', 'SHFE', 'au', 'OPTION', 'au2612', 202612, 920, 'C', 1000, 0.02, 1),
    ('au2612P920', 'SHFE', 'au', 'OPTION', 'au2612', 202612, 920, 'P', 1000, 0.02, 1),
    ('ad2604C26200', 'DCE', 'ad', 'OPTION', 'ad2604', 202604, 26200, 'C', 5, 1, 1),
    ('ad2605', 'DCE', 'ad', 'FUTURE', NULL, 202605, NULL, NULL, 5, 1, 1)
ON CONFLICT (id) DO NOTHING;

INSERT INTO strategies (id, name, strategy_type, status, version, config_json)
VALUES
    ('TEST-STRAT-OPT-01', 'au 期权做市', 'option_quoting', 'ACTIVE', 'v0.1.0', '{"underlying":"au2612"}'),
    ('TEST-STRAT-HEDGE-01', 'au 期货对冲', 'simple_hedging', 'ACTIVE', 'v0.1.0', '{"underlying":"au2612"}'),
    ('TEST-STRAT-PAIR-01', 'ag 跨期', 'futures_pair', 'SHADOW', 'v0.1.0', '{"leg1":"ag2612","leg2":"ag2702"}')
ON CONFLICT (id) DO NOTHING;

INSERT INTO orders
    (client_order_id, account_id, instrument_id, side, offset_flag, price, qty, filled_qty,
     status, source)
VALUES
    (900000001, 'TEST-001', 'au2612C920', 'B', 'OPEN', 15.82, 2, 2, 'FILLED', 'test'),
    (900000002, 'TEST-001', 'au2612P900', 'S', 'OPEN', 6.88, 2, 0, 'OPEN', 'test'),
    (900000003, 'TEST-001', 'au2612', 'S', 'OPEN', 918.40, 1, 1, 'FILLED', 'test'),
    (900000004, 'TEST-001', 'ad2605', 'B', 'OPEN', 7819.00, 1, 0, 'CANCELED', 'test')
ON CONFLICT (client_order_id) DO NOTHING;

INSERT INTO positions (account_id, instrument_id, long_qty, short_qty, avg_price)
VALUES
    ('TEST-001', 'au2612', 2, 0, 918.42),
    ('TEST-001', 'au2612C920', 0, 6, 8.12),
    ('TEST-001', 'au2612P900', 4, 0, 5.36),
    ('TEST-001', 'ad2605', 0, 1, 7821.00)
ON CONFLICT (account_id, instrument_id) DO UPDATE
SET long_qty = EXCLUDED.long_qty,
    short_qty = EXCLUDED.short_qty,
    avg_price = EXCLUDED.avg_price,
    updated_at = now();

INSERT INTO audit_log (actor, action, target, payload_json)
VALUES
    ('test_admin', 'SEED', 'shadow', '{"source":"tests/seed/shadow-seed.sql"}');

INSERT INTO deployments (strategy_id, version, target, mode, status)
VALUES
    ('TEST-STRAT-OPT-01', 'v0.1.0', 'sim-1', 'ACTIVE', 'ACTIVE'),
    ('TEST-STRAT-HEDGE-01', 'v0.1.0', 'sim-1', 'ACTIVE', 'ACTIVE'),
    ('TEST-STRAT-PAIR-01', 'v0.1.0', 'sim-1', 'SHADOW', 'SHADOW');

INSERT INTO runtime_instances (instance_id, strategy_id, actual_version, status, pid)
VALUES
    ('sim-1-au-opt', 'TEST-STRAT-OPT-01', 'v0.1.0', 'UP', 41001),
    ('sim-1-au-hedge', 'TEST-STRAT-HEDGE-01', 'v0.1.0', 'UP', 41002)
ON CONFLICT (instance_id) DO NOTHING;

INSERT INTO indicator_defs
    (id, name, indicator_type, symbol, timeframe, params_json, unit, color, warning_threshold, critical_threshold)
VALUES
    ('iv_atm_au', 'AU 平值 IV', 'OPT_ATM_IV', 'au2612', '1m', '{"expiry":"202612","atmWindow":2}', '%', '#f5a623', 22, 28),
    ('iv_rank_au', 'AU IV Rank', 'OPT_IV_RANK', 'au2612', '1d', '{"lookback":252,"minSamples":60}', '0-100', '#4fc3f7', 70, 85),
    ('rr25_au', 'AU 25Δ RR', 'OPT_25D_RR', 'au2612', '1m', '{"delta":0.25,"expiry":"202612"}', 'vol pt', '#ab47bc', 3, 5),
    ('spread_au', 'AU 盘口价差', 'SPREAD_TICKS', 'au2612', '1s', '{"levels":1}', 'tick', '#26a69a', 2, 4),
    ('delta_pf', '组合 Delta', 'PORTFOLIO_GREEK', 'PORTFOLIO', '1s', '{"greek":"delta","multiplier":"cash"}', '元', '#ffb74d', 150, 200),
    ('vega_pf', '组合 Vega', 'PORTFOLIO_GREEK', 'PORTFOLIO', '1s', '{"greek":"vega","unit":"per_vol_point"}', '元/vol', '#ef5350', 3000, 5000),
    ('fut_ema_au', 'AU EMA 快慢差', 'FUT_EMA', 'au2612', '1m', '{"fast":12,"slow":48}', '元', '#4fc3f7', 1, 2)
ON CONFLICT (id) DO NOTHING;

INSERT INTO indicator_values (indicator_id, ts, value, status, message)
SELECT 'iv_atm_au', now() - (n || ' minutes')::interval, 18.4 + (n % 5) * 0.2, 'OK', ''
FROM generate_series(1, 30) AS n
ON CONFLICT DO NOTHING;

INSERT INTO indicator_values (indicator_id, ts, value, status, message)
VALUES
    ('iv_atm_au', now(), 19.2, 'OK', ''),
    ('iv_rank_au', now(), 63.5, 'OK', ''),
    ('rr25_au', now(), 1.8, 'OK', ''),
    ('spread_au', now(), 1.0, 'OK', ''),
    ('delta_pf', now(), 128.4, 'OK', ''),
    ('vega_pf', now(), -3240, 'OK', '')
ON CONFLICT DO NOTHING;

INSERT INTO system_state (key, value)
VALUES ('reduce_only', 'false'), ('trading_enabled', 'true')
ON CONFLICT (key) DO NOTHING;

INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
VALUES
    ('TR0001', 900000001, 'au2612C920', 'B', 15.82, 2, 0.02),
    ('TR0002', 900000003, 'au2612', 'S', 918.40, 1, 0.09)
ON CONFLICT (trade_id) DO NOTHING;
