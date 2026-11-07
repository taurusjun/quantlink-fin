INSERT INTO accounts (id,name,broker,balance,available,margin,account_type,venue_id,investor_id,broker_id,status)
VALUES ('SIMLOCAL-001','SimLocal 模拟账户','SIMLOCAL',1000000,800000,200000,'TRADING','SIMLOCAL','','SIM','ACTIVE')
ON CONFLICT (id) DO UPDATE SET venue_id='SIMLOCAL', account_type='TRADING';

INSERT INTO ors_instances
 (ors_id, agent_id, venue_id, account_id, adapter_kind, process_key, status, fencing_token,
  order_stream, cancel_stream, update_stream, trade_stream, md_stream, config_hash, last_heartbeat)
VALUES
 ('ors-simlocal-001', 'agent-control-local', 'SIMLOCAL', 'SIMLOCAL-001', 'SIM', 'sim-exchange',
  'RUNNING', 2, 2120, 2121, 2122, 2123, 1001, 'simlocal', now()),
 ('ors-simnow-test-001', 'agent-simnow-01', 'SIMNOW', 'TEST-001', 'CTP', 'runtime-agent:agent-simnow-01',
  'STOPPED', 1000, 2100, 2101, 2102, 2103, 1100, 'runtime-agent:agent-simnow-01', null),
 ('ors-shengli-test-shengli', 'agent-shengli-01', 'SIMSHENGLI', 'TEST-SHENGLI', 'CTP',
  'runtime-agent:agent-shengli-01', 'STOPPED', 0, 2110, 2111, 2112, 2113, 1110,
  'runtime-agent:agent-shengli-01', null)
ON CONFLICT (ors_id) DO UPDATE SET
  status=EXCLUDED.status,
  order_stream=EXCLUDED.order_stream,
  cancel_stream=EXCLUDED.cancel_stream,
  update_stream=EXCLUDED.update_stream,
  trade_stream=EXCLUDED.trade_stream,
  updated_at=now();

UPDATE strategy_deployments d
SET target_ors_id='ors-simlocal-001',
    target_agent_id='agent-control-local'
WHERE d.account_id='SIMLOCAL-001';


INSERT INTO agent_strategy_bindings (agent_id, ors_id, strategy_id, strategy_version, status)
SELECT 'agent-control-local', 'ors-simlocal-001', id, version, 'ACTIVE'
FROM strategies
WHERE status IN ('ACTIVE', 'SHADOW')
ON CONFLICT (agent_id, strategy_id) DO UPDATE SET
    ors_id = EXCLUDED.ors_id,
    strategy_version = EXCLUDED.strategy_version,
    status = EXCLUDED.status,
    updated_at = now();
