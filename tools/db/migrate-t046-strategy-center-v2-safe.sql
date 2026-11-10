-- T-030 Strategy Center V2 schema (Phase 1)
-- Shadow DB migration. Safe to run once; review before production.

BEGIN;

-- 1. Counterparty / exchange membership
CREATE TABLE IF NOT EXISTS counterparty_exchange (
    counterparty_id TEXT NOT NULL REFERENCES venue_configs(id),
    exchange TEXT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (counterparty_id, exchange)
);

INSERT INTO counterparty_exchange (counterparty_id, exchange) VALUES
    ('SIMLOCAL', 'SIM'),
    ('SIMLOCAL', 'SHFE'),
    ('SIMVENUE', 'SIM'),
    ('SIMVENUE', 'SHFE'),
    ('SIMNOW', 'SHFE'),
    ('SIMNOW', 'DCE'),
    ('SIMNOW', 'CZCE'),
    ('SIMNOW', 'CFFEX'),
    ('SIMSHENGLI', 'SHFE'),
    ('SIMSHENGLI', 'DCE'),
    ('SIMSHENGLI', 'CZCE'),
    ('SIMSHENGLI', 'CFFEX')
ON CONFLICT DO NOTHING;

-- 2. Books
CREATE TABLE IF NOT EXISTS books (
    book_id UUID PRIMARY KEY,
    book_type TEXT NOT NULL CHECK (book_type IN ('STRATEGY', 'MANUAL', 'UNASSIGNED')),
    account_id TEXT REFERENCES accounts(id),
    counterparty_id TEXT REFERENCES venue_configs(id),
    owner_user_id TEXT,
    display_name TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_books_manual_account
    ON books(account_id) WHERE book_type = 'MANUAL';
CREATE UNIQUE INDEX IF NOT EXISTS uq_books_unassigned_account
    ON books(account_id) WHERE book_type = 'UNASSIGNED';
CREATE UNIQUE INDEX IF NOT EXISTS uq_books_strategy
    ON books(display_name) WHERE book_type = 'STRATEGY';

-- V2 clean bootstrap. This product does not migrate V1 execution/position data.

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5('MANUAL-' || id)::uuid, 'MANUAL', id, venue_id, 'MANUAL-' || id
FROM accounts
ON CONFLICT (book_id) DO NOTHING;

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5('UNASSIGNED-' || id)::uuid, 'UNASSIGNED', id, venue_id, 'UNASSIGNED-' || id
FROM accounts
ON CONFLICT (book_id) DO NOTHING;

CREATE TABLE IF NOT EXISTS book_positions (
    book_id UUID NOT NULL REFERENCES books(book_id),
    book_type TEXT NOT NULL CHECK (book_type IN ('MANUAL', 'UNASSIGNED')),
    account_id TEXT NOT NULL REFERENCES accounts(id),
    counterparty_id TEXT NOT NULL REFERENCES venue_configs(id),
    exchange TEXT NOT NULL,
    instrument_id TEXT NOT NULL REFERENCES instruments(id),
    source TEXT NOT NULL DEFAULT 'LEDGER',
    as_of TIMESTAMPTZ NOT NULL DEFAULT now(),
    stale BOOLEAN NOT NULL DEFAULT FALSE,
    long_qty INTEGER NOT NULL DEFAULT 0,
    short_qty INTEGER NOT NULL DEFAULT 0,
    today_long INTEGER NOT NULL DEFAULT 0,
    today_short INTEGER NOT NULL DEFAULT 0,
    yesterday_long INTEGER NOT NULL DEFAULT 0,
    yesterday_short INTEGER NOT NULL DEFAULT 0,
    avg_price NUMERIC(20,6) NOT NULL DEFAULT 0,
    realized_pnl NUMERIC(20,6) NOT NULL DEFAULT 0,
    fees NUMERIC(20,6) NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (book_id, account_id, exchange, instrument_id)
);

-- 3. Strategy binding/version fields
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS parent_strategy_id TEXT REFERENCES strategies(id);
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS forked_from_version TEXT;
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS bound_agent_id TEXT;
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS bound_counterparty_id TEXT;
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS bound_account_id TEXT;
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS bound_ors_id TEXT;
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS strategy_status TEXT NOT NULL DEFAULT 'DRAFT';
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS deployment_status TEXT NOT NULL DEFAULT 'UNBOUND';
ALTER TABLE strategies ADD COLUMN IF NOT EXISTS current_version TEXT;
CREATE TABLE IF NOT EXISTS strategy_versions (
    strategy_id TEXT NOT NULL REFERENCES strategies(id),
    version TEXT NOT NULL,
    config_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    parent_version TEXT,
    created_by TEXT NOT NULL DEFAULT 'system',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    change_note TEXT NOT NULL DEFAULT '',
    PRIMARY KEY (strategy_id, version)
);
-- 4. Strategy positions
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS book_id UUID REFERENCES books(book_id);
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS position_epoch BIGINT NOT NULL DEFAULT 0;
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS counterparty_id TEXT;
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS exchange TEXT NOT NULL DEFAULT 'SIM';
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS source TEXT NOT NULL DEFAULT 'LEDGER';
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS as_of TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS stale BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS realized_pnl NUMERIC(20,6) NOT NULL DEFAULT 0;
ALTER TABLE strategy_positions ADD COLUMN IF NOT EXISTS fees NUMERIC(20,6) NOT NULL DEFAULT 0;

-- Create strategy books for existing strategies before backfilling orders.
INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5('STRATEGY-' || s.id)::uuid, 'STRATEGY',
       COALESCE(s.bound_account_id, a.id),
       COALESCE(s.bound_counterparty_id, a.venue_id), s.id
FROM strategies s
LEFT JOIN LATERAL (
    SELECT id, venue_id FROM accounts
    WHERE id = s.bound_account_id LIMIT 1
) a ON TRUE
WHERE COALESCE(s.bound_account_id, a.id) IS NOT NULL
ON CONFLICT DO NOTHING;

UPDATE strategy_positions p
SET book_id = COALESCE(
        (SELECT b.book_id FROM books b WHERE b.book_type = 'STRATEGY'
           AND b.display_name = p.strategy_id LIMIT 1),
        (SELECT b.book_id FROM books b WHERE b.book_type = 'MANUAL'
           AND b.account_id = p.account_id LIMIT 1))
WHERE p.book_id IS NULL;
UPDATE strategy_positions p
SET counterparty_id = a.venue_id
FROM accounts a
WHERE p.account_id = a.id AND p.counterparty_id IS NULL;

ALTER TABLE strategy_positions ALTER COLUMN book_id SET NOT NULL;
ALTER TABLE strategy_positions ALTER COLUMN counterparty_id SET NOT NULL;
ALTER TABLE strategy_positions DROP CONSTRAINT IF EXISTS strategy_positions_pkey;
ALTER TABLE strategy_positions
    ADD CONSTRAINT strategy_positions_pkey
    PRIMARY KEY (book_id, position_epoch, account_id, exchange, instrument_id);

-- 5. Orders
ALTER TABLE orders ADD COLUMN IF NOT EXISTS book_id UUID REFERENCES books(book_id);
ALTER TABLE orders ADD COLUMN IF NOT EXISTS counterparty_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS exchange TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS deployment_id BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS deployment_generation BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS environment TEXT NOT NULL DEFAULT 'SHADOW';
ALTER TABLE orders ADD COLUMN IF NOT EXISTS order_epoch BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS last_update_ors_id TEXT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS last_update_fencing_token BIGINT;

CREATE INDEX IF NOT EXISTS idx_orders_book_strategy ON orders(book_id, strategy_id, account_id);

-- 6. Trades
ALTER TABLE trades ADD COLUMN IF NOT EXISTS book_id UUID REFERENCES books(book_id);
ALTER TABLE trades ADD COLUMN IF NOT EXISTS strategy_id TEXT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS counterparty_id TEXT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS exchange TEXT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS deployment_id BIGINT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS deployment_generation BIGINT NOT NULL DEFAULT 0;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS environment TEXT NOT NULL DEFAULT 'SHADOW';
ALTER TABLE trades ADD COLUMN IF NOT EXISTS ors_id TEXT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS fencing_token BIGINT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS route_id TEXT;
ALTER TABLE trades ADD COLUMN IF NOT EXISTS order_epoch BIGINT NOT NULL DEFAULT 0;

UPDATE orders o
SET book_id = COALESCE(
        (SELECT b.book_id FROM books b WHERE b.book_type = 'STRATEGY'
           AND b.display_name = o.strategy_id LIMIT 1),
        (SELECT b.book_id FROM books b WHERE b.book_type = 'MANUAL'
           AND b.account_id = o.account_id LIMIT 1))
WHERE o.book_id IS NULL;
UPDATE orders o SET counterparty_id = a.venue_id
FROM accounts a WHERE o.account_id = a.id AND o.counterparty_id IS NULL;
UPDATE orders o SET exchange = i.exchange
FROM instruments i WHERE o.instrument_id = i.id AND o.exchange IS NULL;

UPDATE trades t
SET book_id = COALESCE(o.book_id,
        (SELECT b.book_id FROM books b WHERE b.book_type = 'MANUAL'
           AND b.account_id = t.account_id LIMIT 1)),
    counterparty_id = COALESCE(t.counterparty_id, o.counterparty_id, a.venue_id),
    exchange = COALESCE(t.exchange, o.exchange, i.exchange)
FROM accounts a, instruments i, orders o
WHERE t.account_id = a.id
  AND t.instrument_id = i.id
  AND o.client_order_id = t.client_order_id;

ALTER TABLE orders ALTER COLUMN book_id SET NOT NULL;
ALTER TABLE orders ALTER COLUMN counterparty_id SET NOT NULL;
ALTER TABLE orders ALTER COLUMN exchange SET NOT NULL;
ALTER TABLE trades ALTER COLUMN book_id SET NOT NULL;
ALTER TABLE trades ALTER COLUMN counterparty_id SET NOT NULL;
ALTER TABLE trades ALTER COLUMN exchange SET NOT NULL;

CREATE INDEX IF NOT EXISTS idx_trades_book_strategy ON trades(book_id, strategy_id, account_id);

-- 7. Account PnL snapshots
CREATE TABLE IF NOT EXISTS account_pnl_snapshot (
    account_id TEXT NOT NULL REFERENCES accounts(id),
    trading_day DATE NOT NULL,
    as_of TIMESTAMPTZ NOT NULL,
    equity NUMERIC(20,6) NOT NULL DEFAULT 0,
    cash NUMERIC(20,6) NOT NULL DEFAULT 0,
    deposit NUMERIC(20,6) NOT NULL DEFAULT 0,
    withdraw NUMERIC(20,6) NOT NULL DEFAULT 0,
    realized NUMERIC(20,6) NOT NULL DEFAULT 0,
    unrealized NUMERIC(20,6) NOT NULL DEFAULT 0,
    fees NUMERIC(20,6) NOT NULL DEFAULT 0,
    source TEXT NOT NULL DEFAULT 'COUNTER',
    stale BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (account_id, trading_day, as_of)
);

-- 8. Permissions
CREATE TABLE IF NOT EXISTS user_account_permission (
    user_id BIGINT NOT NULL REFERENCES users(id),
    account_id TEXT NOT NULL REFERENCES accounts(id),
    role TEXT NOT NULL CHECK (role IN ('VIEWER', 'TRADER', 'ADMIN')),
    granted_by TEXT NOT NULL DEFAULT 'system',
    granted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (user_id, account_id)
);

-- 9. Unassigned ledger
CREATE TABLE IF NOT EXISTS unassigned_trade (
    unassigned_id BIGSERIAL PRIMARY KEY,
    trade_id TEXT NOT NULL,
    client_order_id BIGINT,
    account_id TEXT NOT NULL REFERENCES accounts(id),
    counterparty_id TEXT NOT NULL REFERENCES venue_configs(id),
    exchange TEXT NOT NULL,
    instrument_id TEXT NOT NULL REFERENCES instruments(id),
    side TEXT NOT NULL,
    price NUMERIC(20,6) NOT NULL DEFAULT 0,
    qty INTEGER NOT NULL DEFAULT 0,
    source TEXT NOT NULL DEFAULT 'EXTERNAL',
    status TEXT NOT NULL DEFAULT 'OPEN',
    assigned_to_book_id UUID REFERENCES books(book_id),
    assigned_by TEXT,
    assigned_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trade_id)
);
CREATE TABLE IF NOT EXISTS position_assignment (
    assignment_id BIGSERIAL PRIMARY KEY,
    trade_id TEXT NOT NULL,
    from_book_id UUID,
    to_book_id UUID NOT NULL REFERENCES books(book_id),
    qty INTEGER NOT NULL,
    reason TEXT NOT NULL DEFAULT '',
    approved_by TEXT NOT NULL DEFAULT 'system',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 10. Constraints/invariants
CREATE UNIQUE INDEX IF NOT EXISTS uq_accounts_counterparty_v1 ON accounts(venue_id);
CREATE UNIQUE INDEX IF NOT EXISTS uq_strategy_active_deployment
    ON strategy_deployments(strategy_id) WHERE status = 'ACTIVE';
CREATE INDEX IF NOT EXISTS idx_upsert_strategy_book ON books(account_id, book_type);

-- 11. Strategy PnL time series
-- Strategy PnL time series; populated by StrategyPnlSnapshotService.
CREATE TABLE IF NOT EXISTS strategy_pnl_snapshot (
    strategy_id     TEXT NOT NULL REFERENCES strategies(id) ON DELETE CASCADE,
    as_of           TIMESTAMPTZ NOT NULL,
    cash_flow       NUMERIC(20,6) NOT NULL DEFAULT 0,
    market_value    NUMERIC(20,6) NOT NULL DEFAULT 0,
    fees            NUMERIC(20,6) NOT NULL DEFAULT 0,
    pnl             NUMERIC(20,6) NOT NULL DEFAULT 0,
    source          TEXT NOT NULL DEFAULT 'STRATEGY_LEDGER',
    positions_json  JSONB NOT NULL DEFAULT '[]'::jsonb,
    PRIMARY KEY (strategy_id, as_of)
);
CREATE INDEX IF NOT EXISTS idx_strategy_pnl_snapshot_time
    ON strategy_pnl_snapshot (strategy_id, as_of DESC);

-- T-030 indicator definitions consumed by IndicatorEngine.
-- The engine writes these IDs directly; without definitions the values were
-- silently dropped and every cockpit card stayed empty.

INSERT INTO indicator_defs
    (id, name, indicator_type, symbol, strategy_id, timeframe, params_json, unit, color,
     warning_threshold, critical_threshold, enabled)
VALUES
    ('spread_au', 'au2612 买卖价差', 'SPREAD', 'au2612', NULL, '1m', '{}', 'tick', '#f5a623', 3, 6, TRUE),
    ('fut_ema_au', 'au2612 EMA 差', 'EMA', 'au2612', NULL, '1m', '{}', '元', '#4caf50', NULL, NULL, TRUE),
    ('iv_atm_au', 'au2612 平值 IV', 'OPT_ATM_IV', 'au2612', NULL, '1m', '{}', '%', '#7e57c2', 35, 50, TRUE),
    ('iv_rank_au', 'au2612 IV Rank', 'OPT_IV_RANK', 'au2612', NULL, '1m', '{}', '0-100', '#26a69a', 70, 90, TRUE),
    ('rr25_au', 'au2612 25Δ 风险逆转', 'OPT_25D_RR', 'au2612', NULL, '1m', '{}', 'vol pt', '#ef5350', NULL, NULL, TRUE),
    ('delta_pf', '组合 Delta', 'DELTA', 'PORTFOLIO', NULL, '1m', '{}', '元', '#42a5f5', 200, 400, TRUE),
    ('vega_pf', '组合 Vega', 'VEGA', 'PORTFOLIO', NULL, '1m', '{}', '元/vol', '#ab47bc', 5000, 10000, TRUE)
ON CONFLICT (id) DO UPDATE SET
    enabled = TRUE,
    updated_at = now();

-- Pair indicators must follow the current two legs, including after an edit.
UPDATE indicator_defs d
SET symbol = c.leg1 || '/' || c.leg2,
    updated_at = now()
FROM strategy_pair_configs c
WHERE d.strategy_id = c.strategy_id
  AND d.indicator_type LIKE 'PAIR_%';

COMMIT;
