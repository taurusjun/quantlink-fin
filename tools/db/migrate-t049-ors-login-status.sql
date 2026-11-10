-- T-049: account session login status reported by the CTP adapter.

BEGIN;

ALTER TABLE ors_instances
    ADD COLUMN IF NOT EXISTS login_status TEXT NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN IF NOT EXISTS login_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS login_message TEXT NOT NULL DEFAULT '';

COMMIT;
