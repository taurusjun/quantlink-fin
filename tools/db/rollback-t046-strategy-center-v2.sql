-- Destructive rollback for the T-046 schema. Run only on an isolated copy or
-- after a verified backup. It intentionally does not restore V1 execution data.
BEGIN;

DROP TABLE IF EXISTS strategy_pnl_snapshot;
DROP TABLE IF EXISTS position_assignment;
DROP TABLE IF EXISTS unassigned_trade;
DROP TABLE IF EXISTS strategy_versions;
DROP TABLE IF EXISTS book_positions;

ALTER TABLE trades
    DROP COLUMN IF EXISTS book_id,
    DROP COLUMN IF EXISTS strategy_id,
    DROP COLUMN IF EXISTS counterparty_id,
    DROP COLUMN IF EXISTS exchange,
    DROP COLUMN IF EXISTS deployment_id,
    DROP COLUMN IF EXISTS deployment_generation,
    DROP COLUMN IF EXISTS environment,
    DROP COLUMN IF EXISTS ors_id,
    DROP COLUMN IF EXISTS fencing_token,
    DROP COLUMN IF EXISTS route_id,
    DROP COLUMN IF EXISTS order_epoch;

ALTER TABLE orders
    DROP COLUMN IF EXISTS book_id,
    DROP COLUMN IF EXISTS counterparty_id,
    DROP COLUMN IF EXISTS exchange,
    DROP COLUMN IF EXISTS deployment_id,
    DROP COLUMN IF EXISTS deployment_generation,
    DROP COLUMN IF EXISTS environment,
    DROP COLUMN IF EXISTS order_epoch,
    DROP COLUMN IF EXISTS last_update_ors_id,
    DROP COLUMN IF EXISTS last_update_fencing_token;

ALTER TABLE strategy_positions
    DROP COLUMN IF EXISTS book_id,
    DROP COLUMN IF EXISTS position_epoch,
    DROP COLUMN IF EXISTS counterparty_id,
    DROP COLUMN IF EXISTS exchange,
    DROP COLUMN IF EXISTS source,
    DROP COLUMN IF EXISTS as_of,
    DROP COLUMN IF EXISTS stale,
    DROP COLUMN IF EXISTS realized_pnl,
    DROP COLUMN IF EXISTS fees;

ALTER TABLE strategies
    DROP COLUMN IF EXISTS parent_strategy_id,
    DROP COLUMN IF EXISTS forked_from_version,
    DROP COLUMN IF EXISTS bound_agent_id,
    DROP COLUMN IF EXISTS bound_counterparty_id,
    DROP COLUMN IF EXISTS bound_account_id,
    DROP COLUMN IF EXISTS bound_ors_id,
    DROP COLUMN IF EXISTS strategy_status,
    DROP COLUMN IF EXISTS deployment_status,
    DROP COLUMN IF EXISTS current_version;

DROP TABLE IF EXISTS account_pnl_snapshot;
DROP TABLE IF EXISTS user_account_permission;
DROP TABLE IF EXISTS books;
DROP TABLE IF EXISTS counterparty_exchange;

COMMIT;
