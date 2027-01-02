-- T-062 / V3 M0a: VenueSession stream per ORS.
-- New stream must be unique per (channel, stream, writerRole).
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS session_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS session_stream INTEGER NOT NULL DEFAULT 0;

-- 190/current test allocation. Values are deliberately outside MD/exec ranges.
UPDATE ors_instances SET session_stream = 4100
WHERE ors_id = 'ors-simnow-test-001' AND session_stream = 0;
UPDATE ors_instances SET session_stream = 4110
WHERE ors_id = 'ors-guosheng-test-guosheng' AND session_stream = 0;
UPDATE ors_instances SET session_stream = 4120
WHERE ors_id = 'ors-simvenue-001' AND session_stream = 0;

CREATE UNIQUE INDEX IF NOT EXISTS uq_ors_session_stream_writer
ON ors_instances(session_channel, session_stream)
WHERE session_stream > 0;
