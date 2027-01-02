-- T-060 A0: venue identity and stream metadata.
-- Safe to re-run. Does NOT delete venue/account/order data.
-- Apply only after the T-060 archive/rollback point is recorded.

ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS position_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS position_stream INTEGER NOT NULL DEFAULT 0;
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS account_stream INTEGER NOT NULL DEFAULT 2007;
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS order_snapshot_stream INTEGER NOT NULL DEFAULT 2008;
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS trade_snapshot_stream INTEGER NOT NULL DEFAULT 2009;

-- REPLAY is metadata only; venue_type must not drive routing.
ALTER TABLE venue_configs DROP CONSTRAINT IF EXISTS venue_configs_venue_type_check;
ALTER TABLE venue_configs
    ADD CONSTRAINT venue_configs_venue_type_check
    CHECK (venue_type IN ('SIM', 'CTP', 'REPLAY'));

-- Current baseline (2026-11-12). Split the CTP position writers before
-- enabling both adapters concurrently.
UPDATE ors_instances
SET position_channel = 'aeron:ipc', position_stream = 2006
WHERE ors_id = 'ors-simnow-test-001' AND position_stream = 0;

UPDATE ors_instances
SET position_channel = 'aeron:ipc', position_stream = 2013
WHERE ors_id = 'ors-guosheng-test-guosheng' AND position_stream = 0;

-- SimVenue publishes PositionSnapshotV2 on its own stream; never share 2006.
UPDATE ors_instances
SET position_channel = 'aeron:ipc', position_stream = 2014
WHERE ors_id = 'ors-simvenue-001' AND position_stream = 0;

UPDATE ors_instances SET account_stream=2007, order_snapshot_stream=2008,
    trade_snapshot_stream=2009 WHERE ors_id='ors-simnow-test-001';
UPDATE ors_instances SET account_stream=2015, order_snapshot_stream=2016,
    trade_snapshot_stream=2017 WHERE ors_id='ors-guosheng-test-guosheng';
UPDATE ors_instances SET account_stream=2018, order_snapshot_stream=0,
    trade_snapshot_stream=0 WHERE ors_id='ors-simvenue-001';

COMMENT ON COLUMN ors_instances.position_channel IS
    'Position snapshot Aeron channel; writer must be unique per (channel, stream).';
COMMENT ON COLUMN ors_instances.position_stream IS
    'Position snapshot Aeron stream; 0 means not published by this adapter. SimVenue=2014.';
