-- T-068 manual adjustments of a chain's quote centre, one row per version.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- docs/architecture/33-子策略控制与中枢服务.md §5. A trader shifts the centre
-- at some strikes; every confirmed change (new, edit, reset, rollback) is the
-- chain's next revision, stored whole and never updated except for the centre
-- service's receipt. The latest revision of a chain is the one in force until
-- it expires; an expired or reset revision stays in the table as history.
--
-- Management plane boundary: the control plane validates and stores what the
-- trader entered and what the centre service reports. It never applies an
-- offset to a curve: the centre service does, and publishes both curves.

BEGIN;

CREATE TABLE IF NOT EXISTS option_centre_adjustments (
    id            BIGSERIAL PRIMARY KEY,
    -- the centre service's chain id: the chain's futures contract
    chain_id      TEXT NOT NULL,
    revision      BIGINT NOT NULL CHECK (revision > 0),
    -- {"<strike>": <IV offset as a decimal, 0.005 = 0.5 vol point>}; strikes not listed are 0.
    -- Call and put at one strike share the offset. Empty object: no adjustment (a reset).
    offsets       JSONB NOT NULL,
    -- the batch parameters that generated the offsets, as entered: range, a, b, c, F; null for hand edits
    batch         JSONB,
    -- DAY_CLOSE: in force through the close of expiry_day (a trading day);
    -- PERIOD: until the chain itself expires (the next month is another chain_id)
    expiry_kind   TEXT NOT NULL CHECK (expiry_kind IN ('DAY_CLOSE', 'PERIOD')),
    expiry_day    DATE,
    reason        TEXT NOT NULL,
    operator      TEXT NOT NULL,
    request_id    TEXT NOT NULL DEFAULT '',
    -- the revision this one replaced, as the trader saw it (optimistic concurrency)
    base_revision BIGINT NOT NULL DEFAULT 0,
    submitted_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- the centre service's receipt: its frames carry this revision / it stopped applying it
    applied_at    TIMESTAMPTZ,
    expired_at    TIMESTAMPTZ,
    -- set once the ack monitor found it not applied in time
    timeout_at    TIMESTAMPTZ,
    UNIQUE (chain_id, revision),
    CHECK ((expiry_kind = 'DAY_CLOSE') = (expiry_day IS NOT NULL))
);

CREATE INDEX IF NOT EXISTS option_centre_adjustments_open
    ON option_centre_adjustments (submitted_at)
    WHERE applied_at IS NULL AND timeout_at IS NULL;

COMMIT;
