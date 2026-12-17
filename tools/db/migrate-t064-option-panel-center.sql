-- T-064 option panel quote-centre backup.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- The quote centre is computed by the runtime panel process (OptionPanelMain):
-- a one-trading-day EMA whose band is calibrated on the last two trading days,
-- so it needs four trading days of frames before it is tradable. The process
-- keeps it in a local file; this table is the backup copy in the live
-- database, so a new host or a lost disk does not start the centre over.
--
-- Management plane boundary: the control plane stores the state exactly as the
-- runtime sends it and hands it back on request; it never reads or derives
-- anything from it.

BEGIN;

CREATE TABLE IF NOT EXISTS option_panel_center_state (
    chain_id     TEXT PRIMARY KEY,
    -- the centre definition the state belongs to; another one is not restored
    algorithm    TEXT NOT NULL,
    -- when the runtime saved it; an older copy never replaces a newer one
    saved_at     TIMESTAMPTZ NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    state        JSONB NOT NULL
);

COMMIT;
