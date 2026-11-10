-- Remove reconciliation scopes for strategies that no longer exist.
-- Current strategies/positions/orders/trades are preserved.
BEGIN;
DELETE FROM reconciliation_runs
WHERE scope_type = 'STRATEGY'
  AND scope_id NOT IN (SELECT id FROM strategies);
DELETE FROM reconciliation_status
WHERE scope_type = 'STRATEGY'
  AND scope_id NOT IN (SELECT id FROM strategies);
COMMIT;
