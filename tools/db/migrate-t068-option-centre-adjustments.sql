-- T-068 manual adjustments of a chain's quote centre (docs/architecture/33 §5).
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- Three tables, written by three different parties at three different times:
--   option_centre_adjustments        the trader's instruction, written when it is confirmed
--                                     and never changed afterwards;
--   option_centre_adjustment_events  every receipt about an instruction, appended as it
--                                     arrives (centre service received / published / expired /
--                                     replaced, each strategy that took it, timeout, superseded);
--   option_centre_adjustment_values  the numbers the centre service actually priced with: its
--                                     first frame carrying the revision and its last one.
--
-- Management plane boundary: the control plane validates and stores what the trader
-- entered and what the runtime reports. It never applies an offset to a curve and never
-- computes a centre: the centre service does, and reports the values it used.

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
    -- the revision the trader's draft started from (optimistic concurrency)
    base_revision BIGINT NOT NULL DEFAULT 0,
    submitted_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (chain_id, revision),
    CHECK ((expiry_kind = 'DAY_CLOSE') = (expiry_day IS NOT NULL))
);

CREATE TABLE IF NOT EXISTS option_centre_adjustment_events (
    id          BIGSERIAL PRIMARY KEY,
    chain_id    TEXT NOT NULL,
    revision    BIGINT NOT NULL,
    -- RECEIVED          the centre service holds it (saved to its local file)
    -- APPLIED           the centre service published a frame carrying it
    -- STRATEGY_APPLIED  a strategy prices with a frame carrying it (source = strategy id)
    -- EXPIRED           it went out of force at its expiry
    -- REPLACED          a newer revision took its place after it was applied
    -- SUPERSEDED        a newer revision was confirmed before it was ever applied
    -- TIMEOUT           not applied within the control plane's limit (it may still apply later)
    -- REJECTED          the centre service could not read it (detail says why)
    stage       TEXT NOT NULL CHECK (stage IN ('RECEIVED', 'APPLIED', 'STRATEGY_APPLIED', 'EXPIRED',
                                               'REPLACED', 'SUPERSEDED', 'TIMEOUT', 'REJECTED')),
    -- who reported it: the centre service id, a strategy id, or 'control-plane'
    source      TEXT NOT NULL,
    frame_seq   BIGINT,
    frame_time  TIMESTAMPTZ,
    detail      TEXT,
    at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- a receipt sent twice (a retry) is stored once
    UNIQUE (chain_id, revision, stage, source),
    FOREIGN KEY (chain_id, revision) REFERENCES option_centre_adjustments (chain_id, revision) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS option_centre_adjustment_events_stage
    ON option_centre_adjustment_events (stage, chain_id, revision);

CREATE TABLE IF NOT EXISTS option_centre_adjustment_values (
    chain_id        TEXT NOT NULL,
    revision        BIGINT NOT NULL,
    -- FIRST: the first frame that carried the revision; LAST: the last one before it went out
    kind            TEXT NOT NULL CHECK (kind IN ('FIRST', 'LAST')),
    frame_seq       BIGINT NOT NULL,
    frame_time      TIMESTAMPTZ NOT NULL,
    strike          DOUBLE PRECISION NOT NULL,
    forward         DOUBLE PRECISION NOT NULL,
    -- IVs as decimals: the fitted centre, the offset, the centre the strategies priced with,
    -- and the band half-width around it
    centre_raw      DOUBLE PRECISION NOT NULL,
    offset_iv       DOUBLE PRECISION NOT NULL,
    centre_adjusted DOUBLE PRECISION NOT NULL,
    theta_c         DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (chain_id, revision, kind, strike),
    FOREIGN KEY (chain_id, revision) REFERENCES option_centre_adjustments (chain_id, revision) ON DELETE CASCADE
);

COMMIT;
