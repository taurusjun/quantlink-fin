INSERT INTO ors_instances
 (ors_id, agent_id, venue_id, account_id, adapter_kind, process_key, status, fencing_token,
  order_stream, cancel_stream, update_stream, trade_stream, md_stream, config_hash, last_heartbeat)
VALUES
 ('ors-simlocal-test-001', 'agent-control-local', 'SIMLOCAL', 'TEST-001', 'SIM', 'in-process',
  'ACTIVE', 2, 0, 0, 0, 0, 0, 'simlocal', now()),
 ('ors-simnow-test-001', 'agent-simnow-01', 'SIMNOW', 'TEST-001', 'CTP', 'quantlink-fin-ctp-adapter.service',
  'RELEASED', 1, 2100, 2101, 2102, 2103, 1100, 'legacy-simnow', null),
 ('ors-shengli-test-shengli', 'agent-shengli-01', 'SIMSHENGLI', 'TEST-SHENGLI', 'CTP',
  'quantlink-fin-ctp-adapter-shengli.service', 'PENDING', 0, 2110, 2111, 2112, 2113, 1110,
  'shengli-test', null)
ON CONFLICT (ors_id) DO UPDATE SET
  status=EXCLUDED.status,
  order_stream=EXCLUDED.order_stream,
  cancel_stream=EXCLUDED.cancel_stream,
  update_stream=EXCLUDED.update_stream,
  trade_stream=EXCLUDED.trade_stream,
  updated_at=now();

UPDATE strategy_deployments d
SET target_ors_id='ors-simlocal-test-001',
    target_agent_id='agent-control-local'
WHERE d.account_id='TEST-001';
