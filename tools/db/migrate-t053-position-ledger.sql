-- P1-02: separate the fill-derived position ledger from the authoritative
-- account position.
--
--   positions        written ONLY by the venue/CTP account snapshot
--   position_ledger  written by fill attribution, used for reconciliation
--
-- Both use the same (account_id, instrument_id) key so a diff is a simple join.
CREATE TABLE IF NOT EXISTS position_ledger (
    account_id       TEXT NOT NULL,
    instrument_id    TEXT NOT NULL,
    long_qty         INTEGER NOT NULL DEFAULT 0,
    short_qty        INTEGER NOT NULL DEFAULT 0,
    today_long       INTEGER NOT NULL DEFAULT 0,
    today_short      INTEGER NOT NULL DEFAULT 0,
    yesterday_long   INTEGER NOT NULL DEFAULT 0,
    yesterday_short  INTEGER NOT NULL DEFAULT 0,
    avg_price        NUMERIC(20, 6) NOT NULL DEFAULT 0,
    long_avg_price   NUMERIC(20, 6) NOT NULL DEFAULT 0,
    short_avg_price  NUMERIC(20, 6) NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, instrument_id)
);

CREATE INDEX IF NOT EXISTS idx_position_ledger_instrument
    ON position_ledger(instrument_id);

-- Reconciliation view: venue truth vs fill-derived ledger.
CREATE OR REPLACE VIEW position_reconciliation AS
SELECT COALESCE(p.account_id, l.account_id) AS account_id,
       COALESCE(p.instrument_id, l.instrument_id) AS instrument_id,
       COALESCE(p.long_qty, 0) AS venue_long,
       COALESCE(p.short_qty, 0) AS venue_short,
       COALESCE(l.long_qty, 0) AS ledger_long,
       COALESCE(l.short_qty, 0) AS ledger_short,
       COALESCE(l.long_qty, 0) - COALESCE(p.long_qty, 0) AS long_diff,
       COALESCE(l.short_qty, 0) - COALESCE(p.short_qty, 0) AS short_diff
FROM positions p
FULL OUTER JOIN position_ledger l
  ON l.account_id = p.account_id AND l.instrument_id = p.instrument_id;
