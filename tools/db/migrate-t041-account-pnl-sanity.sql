-- Account PnL sanity: keep anomalous history visible but not authoritative.
UPDATE account_pnl_snapshot
SET stale = TRUE,
    source = 'REJECTED_OUTLIER'
WHERE ABS(unrealized) > 100000000
   OR ABS(realized) > 100000000
   OR ABS(equity) > 1000000000;

CREATE INDEX IF NOT EXISTS idx_account_pnl_snapshot_latest
    ON account_pnl_snapshot (account_id, as_of DESC);
