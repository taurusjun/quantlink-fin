-- Apply with a maintenance role. Keep enough history for pilot review and
-- CTP reconciliation; partition tables before extending these windows.
DELETE FROM trades WHERE trading_day < CURRENT_DATE - INTERVAL '365 days';
DELETE FROM orders
WHERE trading_day < CURRENT_DATE - INTERVAL '365 days'
  AND status IN ('FILLED', 'CANCELED', 'REJECTED', 'FAILED');
DELETE FROM audit_log WHERE created_at < now() - INTERVAL '730 days';
DELETE FROM strategy_alerts WHERE created_at < now() - INTERVAL '90 days';
DELETE FROM ledger_entries WHERE created_at < now() - INTERVAL '730 days';
