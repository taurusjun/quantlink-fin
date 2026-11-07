INSERT INTO runtime_agents (agent_id, display_name, hostname, endpoint, agent_version, capabilities, status, last_heartbeat, load_json)
VALUES ('agent-simnow-01', 'SimNow CTP Agent', 'VM-0-10-rockylinux', 'local', '0.1.0',
        '{"adapters":["CTP"],"maxSlots":1}'::jsonb, 'ONLINE', now(), '{}'::jsonb)
ON CONFLICT (agent_id) DO UPDATE SET status='ONLINE', last_heartbeat=now(), updated_at=now();

INSERT INTO agent_account_bindings
  (agent_id, venue_id, account_id, adapter_kind, process_key, status, lease_epoch,
   order_stream, cancel_stream, update_stream, trade_stream, md_stream, config_hash, activated_at)
SELECT 'agent-simnow-01', 'SIMNOW', 'TEST-001', 'CTP', 'quantlink-fin-ctp-adapter.service', 'ACTIVE', 1,
       2001, 2004, 2002, 2003, 1001, 'legacy-simnow', now()
WHERE NOT EXISTS (
  SELECT 1 FROM agent_account_bindings
  WHERE account_id='TEST-001' AND status IN ('STARTING','ACTIVE','DRAINING')
);

INSERT INTO agent_leases (lease_id, resource_type, resource_id, agent_id, binding_id, fencing_token, status, acquired_at, expires_at, heartbeat_at)
SELECT '11111111-1111-1111-1111-111111111111'::uuid, 'ACCOUNT', 'TEST-001', b.agent_id, b.binding_id,
       b.lease_epoch, 'ACTIVE', now(), now() + interval '365 days', now()
FROM agent_account_bindings b
WHERE b.account_id='TEST-001'
ON CONFLICT (lease_id) DO NOTHING;

INSERT INTO order_routes
  (route_id, account_id, venue_id, binding_id, agent_id, fencing_token, aeron_channel,
   order_stream, cancel_stream, update_stream, trade_stream, status)
SELECT 'route-TEST-001-SIMNOW', b.account_id, b.venue_id, b.binding_id, b.agent_id, b.lease_epoch,
       'aeron:ipc', b.order_stream, b.cancel_stream, b.update_stream, b.trade_stream, 'ACTIVE'
FROM agent_account_bindings b
WHERE b.account_id='TEST-001'
ON CONFLICT (route_id) DO NOTHING;

UPDATE accounts SET venue_id='SIMNOW', investor_id='142266', broker_id='9999', status='ACTIVE'
WHERE id='TEST-001';

INSERT INTO strategy_deployments
  (strategy_id, strategy_version, config_hash, target_binding_id, target_agent_id, account_id,
   generation, desired_state, actual_state, status, ack_at, requested_by)
SELECT s.id, s.version, 'legacy', b.binding_id, b.agent_id, 'TEST-001',
       1, 'RUNNING', 'UNKNOWN', 'ACTIVE', now(), 'seed'
FROM strategies s
CROSS JOIN agent_account_bindings b
WHERE b.account_id='TEST-001'
  AND NOT EXISTS (
    SELECT 1 FROM strategy_deployments d
    WHERE d.strategy_id=s.id AND d.account_id='TEST-001'
      AND d.status IN ('PENDING','PUSHED','ACKED','ACTIVE')
  );
