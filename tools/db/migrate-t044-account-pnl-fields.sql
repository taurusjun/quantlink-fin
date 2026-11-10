-- Separate counter-authoritative available/margin from cash; keep pre-close baseline.
ALTER TABLE account_pnl_snapshot ADD COLUMN IF NOT EXISTS available NUMERIC(20, 6);
ALTER TABLE account_pnl_snapshot ADD COLUMN IF NOT EXISTS margin NUMERIC(20, 6);
ALTER TABLE account_pnl_snapshot ADD COLUMN IF NOT EXISTS pre_close_equity NUMERIC(20, 6);

-- Backfill the latest PnL row from the latest counter account snapshot when the
-- new fields are still empty. Never use static accounts.available/margin.
UPDATE account_pnl_snapshot p
SET available = s.available,
    margin = s.margin
FROM (
    SELECT DISTINCT ON (account_id) account_id, available, margin
    FROM account_snapshots
    ORDER BY account_id, snapshot_at DESC
) s
WHERE p.account_id = s.account_id
  AND p.available IS NULL
  AND p.as_of = (
      SELECT max(x.as_of) FROM account_pnl_snapshot x WHERE x.account_id = p.account_id
  );
