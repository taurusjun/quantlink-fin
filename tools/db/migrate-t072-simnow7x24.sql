-- Optional SimNow 7x24 test source, isolated from SIMNOW by internal account/agent/ORS/streams.
-- SimNow and SimNow7x24 share the same CTP SimNow investor credentials and MUST NOT run together.
BEGIN;

INSERT INTO venue_configs (id, name, venue_type, enabled, front_address, md_address, broker_id, investor_id, sort_order, updated_at)
VALUES ('SIMNOW7X24', 'SimNow7x24', 'CTP', TRUE,
        'tcp://182.254.243.31:40001', 'tcp://182.254.243.31:40011',
        '9999', '142266', 25, now())
ON CONFLICT (id) DO UPDATE SET
    name = EXCLUDED.name, venue_type = EXCLUDED.venue_type, enabled = EXCLUDED.enabled,
    front_address = EXCLUDED.front_address, md_address = EXCLUDED.md_address,
    broker_id = EXCLUDED.broker_id, investor_id = EXCLUDED.investor_id,
    sort_order = EXCLUDED.sort_order, updated_at = now();

INSERT INTO accounts (id, name, broker, balance, available, margin, account_type, active, venue_id, investor_id, broker_id, status, updated_at)
VALUES ('TEST-7X24', 'SimNow7x24 测试账户', 'SIMNOW7X24', 0, 0, 0, 'TRADING', TRUE,
        'SIMNOW7X24', '142266', '9999', 'ACTIVE', now())
ON CONFLICT (id) DO UPDATE SET
    name = EXCLUDED.name, broker = EXCLUDED.broker, venue_id = EXCLUDED.venue_id,
    investor_id = EXCLUDED.investor_id, broker_id = EXCLUDED.broker_id,
    active = EXCLUDED.active, updated_at = now();

INSERT INTO runtime_agents (agent_id, display_name, hostname, endpoint, agent_version, capabilities, status, load_json, created_at, updated_at)
VALUES ('agent-simnow7x24-01', 'SimNow7x24 CTP Agent', 'localhost', 'local', '0.1.0', '{}'::jsonb,
        'REGISTERED', '{}'::jsonb, now(), now())
ON CONFLICT (agent_id) DO UPDATE SET
    display_name = EXCLUDED.display_name, endpoint = EXCLUDED.endpoint, updated_at = now();

INSERT INTO ors_instances
    (ors_id, agent_id, venue_id, account_id, adapter_kind, process_key, status, pid, error, fencing_token,
     order_channel, order_stream, cancel_channel, cancel_stream, update_channel, update_stream,
     trade_channel, trade_stream, md_channel, md_stream, position_channel, position_stream,
     session_channel, session_stream, account_stream, order_snapshot_stream, trade_snapshot_stream,
     config_hash, created_at, updated_at)
VALUES
    ('ors-simnow7x24-test-7x24', 'agent-simnow7x24-01', 'SIMNOW7X24', 'TEST-7X24', 'CTP',
     'runtime-agent:agent-simnow7x24-01', 'STOPPED', 0, '', 1000,
     'aeron:ipc', 2130, 'aeron:ipc', 2131, 'aeron:ipc', 2132,
     'aeron:ipc', 2133, 'aeron:ipc', 1120, 'aeron:ipc', 2019,
     'aeron:ipc', 4130, 2020, 2021, 2022,
     '', now(), now())
ON CONFLICT (ors_id) DO UPDATE SET
    agent_id = EXCLUDED.agent_id, venue_id = EXCLUDED.venue_id, account_id = EXCLUDED.account_id,
    adapter_kind = EXCLUDED.adapter_kind, process_key = EXCLUDED.process_key,
    order_channel = EXCLUDED.order_channel, order_stream = EXCLUDED.order_stream,
    cancel_channel = EXCLUDED.cancel_channel, cancel_stream = EXCLUDED.cancel_stream,
    update_channel = EXCLUDED.update_channel, update_stream = EXCLUDED.update_stream,
    trade_channel = EXCLUDED.trade_channel, trade_stream = EXCLUDED.trade_stream,
    md_channel = EXCLUDED.md_channel, md_stream = EXCLUDED.md_stream,
    position_channel = EXCLUDED.position_channel, position_stream = EXCLUDED.position_stream,
    session_channel = EXCLUDED.session_channel, session_stream = EXCLUDED.session_stream,
    account_stream = EXCLUDED.account_stream, order_snapshot_stream = EXCLUDED.order_snapshot_stream,
    trade_snapshot_stream = EXCLUDED.trade_snapshot_stream, updated_at = now();

INSERT INTO counterparty_exchange (counterparty_id, exchange, enabled)
SELECT 'SIMNOW7X24', exchange, enabled FROM counterparty_exchange WHERE counterparty_id = 'SIMNOW'
ON CONFLICT DO NOTHING;

INSERT INTO account_risk_limits (account_id, max_open_orders, max_traded_qty, max_gross_position, max_notional, max_daily_loss, updated_at)
SELECT 'TEST-7X24', max_open_orders, max_traded_qty, max_gross_position, max_notional, max_daily_loss, now()
FROM account_risk_limits WHERE account_id = 'TEST-001'
ON CONFLICT (account_id) DO NOTHING;

INSERT INTO instrument_fees
    (account_id, instrument_id, exchange, fee_money_buy, fee_money_sell, fee_volume_buy, fee_volume_sell,
     fee_money_open, fee_money_close, fee_money_close_today, fee_volume_open, fee_volume_close,
     fee_volume_close_today, multiplier, prev_settle, updated_at)
SELECT 'TEST-7X24', instrument_id, exchange, fee_money_buy, fee_money_sell, fee_volume_buy, fee_volume_sell,
       fee_money_open, fee_money_close, fee_money_close_today, fee_volume_open, fee_volume_close,
       fee_volume_close_today, multiplier, prev_settle, now()
FROM instrument_fees WHERE account_id = 'TEST-001'
ON CONFLICT (account_id, instrument_id) DO NOTHING;

INSERT INTO instrument_margins
    (account_id, instrument_id, exchange, hedge_flag, long_margin_ratio_by_money, long_margin_ratio_by_volume,
     short_margin_ratio_by_money, short_margin_ratio_by_volume, is_relative, updated_at)
SELECT 'TEST-7X24', instrument_id, exchange, hedge_flag, long_margin_ratio_by_money, long_margin_ratio_by_volume,
       short_margin_ratio_by_money, short_margin_ratio_by_volume, is_relative, now()
FROM instrument_margins WHERE account_id = 'TEST-001'
ON CONFLICT (account_id, instrument_id, hedge_flag) DO NOTHING;

INSERT INTO books (book_id, book_type, account_id, counterparty_id, owner_user_id, display_name, status, created_at, updated_at)
SELECT CASE book_type WHEN 'MANUAL' THEN md5('MANUAL-TEST-7X24')::uuid
                      WHEN 'UNASSIGNED' THEN md5('UNASSIGNED-TEST-7X24')::uuid END,
       book_type, 'TEST-7X24', 'SIMNOW7X24', owner_user_id,
       book_type || '-TEST-7X24', status, now(), now()
FROM books WHERE account_id = 'TEST-001' AND book_type IN ('MANUAL', 'UNASSIGNED')
ON CONFLICT DO NOTHING;

COMMIT;
