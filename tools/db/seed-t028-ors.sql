-- SimLocal is retired; SimVenue is the supported simulated venue.
INSERT INTO ors_instances
 (ors_id, agent_id, venue_id, account_id, adapter_kind, process_key, status, fencing_token,
  order_stream, cancel_stream, update_stream, trade_stream, md_stream, position_stream,
  account_stream, order_snapshot_stream, trade_snapshot_stream, config_hash, last_heartbeat)
VALUES
 ('ors-simnow-test-001', 'agent-simnow-01', 'SIMNOW', 'TEST-001', 'CTP', 'runtime-agent:agent-simnow-01',
  'STOPPED', 1000, 2100, 2101, 2102, 2103, 1100, 2006, 2007, 2008, 2009, 'runtime-agent:agent-simnow-01', null),
 ('ors-guosheng-test-guosheng', 'agent-guosheng-01', 'SIMGUOSHENG', 'TEST-GUOSHENG', 'CTP',
  'runtime-agent:agent-guosheng-01', 'STOPPED', 0, 2110, 2111, 2112, 2113, 1110, 2013, 2015, 2016, 2017,
  'runtime-agent:agent-guosheng-01', null),
 ('ors-simvenue-001', 'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001', 'SIM',
  'runtime-agent:agent-simvenue-01', 'STOPPED', 0, 3140, 3141, 3142, 3143, 1001, 2014, 2018, 0, 0,
  'runtime-agent:agent-simvenue-01', null)
ON CONFLICT (ors_id) DO UPDATE SET
  status=EXCLUDED.status,
  order_stream=EXCLUDED.order_stream,
  cancel_stream=EXCLUDED.cancel_stream,
  update_stream=EXCLUDED.update_stream,
  trade_stream=EXCLUDED.trade_stream,
  md_stream=EXCLUDED.md_stream,
  position_stream=EXCLUDED.position_stream,
  account_stream=EXCLUDED.account_stream,
  order_snapshot_stream=EXCLUDED.order_snapshot_stream,
  trade_snapshot_stream=EXCLUDED.trade_snapshot_stream,
  updated_at=now();

-- SimLocal strategy bindings were removed with the venue retirement.
