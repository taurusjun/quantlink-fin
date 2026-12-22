-- T-070 strategy_leg_control_state.pnl: each chain's period PnL as the strategy last reported it.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- The strategy marks its options at the instant C curve's vol and reports the PnL per chain with
-- its leg-control receipt, together with the same position at quote mids. Stored as sent.

BEGIN;

ALTER TABLE strategy_leg_control_state
    ADD COLUMN IF NOT EXISTS pnl JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMIT;
