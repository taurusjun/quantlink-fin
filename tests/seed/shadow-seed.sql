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

INSERT INTO runtime_agents (agent_id, display_name, hostname, endpoint, status)
VALUES
    ('agent-simnow-01', 'SimNow CTP Agent', 'shadow-agent', '127.0.0.1:19001', 'REGISTERED'),
    ('agent-guosheng-01', 'SimGuosheng CTP Agent', 'shadow-agent', '127.0.0.1:19002', 'REGISTERED'),
    ('agent-simvenue-01', 'SimVenue Agent', 'shadow-agent', '127.0.0.1:19003', 'REGISTERED')
ON CONFLICT (agent_id) DO NOTHING;

INSERT INTO accounts (id, name, broker, balance, available, margin, account_type, venue_id)
VALUES
    ('TEST-001', 'SimNow 测试账户', 'SIMNOW', 1000000, 800000, 200000, 'TRADING', 'SIMNOW'),
    ('TEST-GUOSHENG', '国盛测试账户', 'SIMGUOSHENG', 1000000, 800000, 200000, 'TRADING', 'SIMGUOSHENG'),
    ('SIMVENUE-001', 'SimVenue 模拟账户', 'SIMVENUE', 1000000, 800000, 200000, 'TRADING', 'SIMVENUE')
ON CONFLICT (id) DO UPDATE SET venue_id = EXCLUDED.venue_id;

INSERT INTO instruments
    (id, exchange, product, instrument_type, underlying_id, expiry, strike, call_put,
     multiplier, tick_size, lot_size)
VALUES
    ('au2612', 'SHFE', 'au', 'FUTURE', NULL, 202612, NULL, NULL, 1000, 0.02, 1),
    ('ag2612', 'SHFE', 'ag', 'FUTURE', NULL, 202612, NULL, NULL, 15, 1, 1),
    ('ag2706', 'SHFE', 'ag', 'FUTURE', NULL, 202706, NULL, NULL, 15, 1, 1),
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
    ('TEST-STRAT-PAIR-01', 'ag 跨期', 'futures_pair', 'SHADOW', 'v0.1.0', '{"leg1":"ag2612","leg2":"ag2706"}')
ON CONFLICT (id) DO NOTHING;

INSERT INTO strategy_pair_configs
    (strategy_id, leg1, leg2, price_ratio, tick_size, alpha, avg_spread_away,
     entry_spread, exit_spread, remove_spread, max_pair_position,
     hedge_timeout_millis, cooldown_millis)
VALUES
    ('TEST-STRAT-PAIR-01', 'ag2612', 'ag2706', 1, 1, 0.0000240672, 100,
     5, 2, 3, 1, 60000, 60000)
ON CONFLICT (strategy_id) DO UPDATE SET
    leg1 = EXCLUDED.leg1, leg2 = EXCLUDED.leg2, updated_at = now();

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
    -- Must match the seeded trades above so reconciliation passes from a clean seed.
    ('TEST-001', 'au2612C920', 2, 0, 15.82),
    ('TEST-001', 'au2612', 0, 1, 918.40)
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

INSERT INTO system_state (key, value)
VALUES ('reduce_only', 'false'), ('trading_enabled', 'true')
ON CONFLICT (key) DO NOTHING;

INSERT INTO trades (trade_id, account_id, client_order_id, instrument_id, side, price, qty, fee)
VALUES
    ('TR0001', 'TEST-001', 900000001, 'au2612C920', 'B', 15.82, 2, 0.02),
    ('TR0002', 'TEST-001', 900000003, 'au2612', 'S', 918.40, 1, 0.09)
ON CONFLICT (account_id, trading_day, trade_id) DO NOTHING;