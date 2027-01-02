-- T-060 rollback: restore the pre-split snapshot streams.
-- This is an operations runbook, not an automatic migration. Stop the
-- SimGuosheng adapter before running it, otherwise two writers use 2007/2008/2009.
BEGIN;
UPDATE ors_instances
SET position_stream = 2006, account_stream = 2007,
    order_snapshot_stream = 2008, trade_snapshot_stream = 2009
WHERE ors_id = 'ors-simnow-test-001';
UPDATE ors_instances
SET position_stream = 2013, account_stream = 2007,
    order_snapshot_stream = 2008, trade_snapshot_stream = 2009
WHERE ors_id = 'ors-guosheng-test-guosheng';
UPDATE ors_instances
SET position_stream = 2014, account_stream = 2018,
    order_snapshot_stream = 0, trade_snapshot_stream = 0
WHERE ors_id = 'ors-simvenue-001';
COMMIT;
-- Verify with tools/db/validate-t060-venue-streams.sql. If both CTP adapters
-- are running, the account/order/trade writer conflicts are expected; stop one
-- adapter or restore its previous stream before starting both.
