INSERT INTO accounts (id, name, broker, balance, available, margin, active, venue_id, investor_id, broker_id, status)
VALUES ('TEST-SHENGLI', '盛立测试账户', 'SIMSHENGLI', 0, 0, 0, true, 'SIMSHENGLI', '99000943', '88888', 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET venue_id='SIMSHENGLI', investor_id='99000943', broker_id='88888';

INSERT INTO runtime_agents (agent_id, display_name, hostname, endpoint, agent_version, capabilities, status, last_heartbeat, load_json)
VALUES ('agent-shengli-01', 'SimShengli CTP Agent', 'shengli-test', '222.71.253.5', '0.1.0',
        '{"adapters":["CTP"],"maxSlots":1}'::jsonb, 'OFFLINE', null, '{}'::jsonb)
ON CONFLICT (agent_id) DO UPDATE SET endpoint='222.71.253.5', status='OFFLINE', updated_at=now();

INSERT INTO agent_account_bindings
  (agent_id, venue_id, account_id, adapter_kind, process_key, status, lease_epoch,
   order_stream, cancel_stream, update_stream, trade_stream, md_stream, config_hash)
SELECT 'agent-shengli-01', 'SIMSHENGLI', 'TEST-SHENGLI', 'CTP', 'quantlink-fin-ctp-adapter-shengli.service',
       'PENDING', 0, 2110, 2111, 2112, 2113, 1100, 'shengli-test'
WHERE NOT EXISTS (
  SELECT 1 FROM agent_account_bindings
  WHERE account_id='TEST-SHENGLI' AND status IN ('STARTING','ACTIVE','DRAINING')
);
