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

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5('MANUAL-' || id)::uuid, 'MANUAL', id, venue_id, 'MANUAL-' || id
FROM accounts
ON CONFLICT (book_id) DO NOTHING;

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5('UNASSIGNED-' || id)::uuid, 'UNASSIGNED', id, venue_id, 'UNASSIGNED-' || id
FROM accounts
ON CONFLICT (book_id) DO NOTHING;

INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
SELECT md5(s.id)::uuid, 'STRATEGY', d.account_id, o.venue_id, s.id
FROM strategies s
LEFT JOIN LATERAL (
    SELECT account_id, target_ors_id
    FROM strategy_deployments
    WHERE strategy_id = s.id
    ORDER BY deployment_id DESC LIMIT 1
) d ON TRUE
LEFT JOIN ors_instances o ON o.ors_id = d.target_ors_id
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
UPDATE strategies SET current_version = version WHERE current_version IS NULL;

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
INSERT INTO strategy_versions (strategy_id, version, config_json, created_by, change_note)
SELECT id, version, config_json, 'migration', 'initial version'
FROM strategies
ON CONFLICT DO NOTHING;

-- Backfill binding fields from latest deployment and ORS.
UPDATE strategies s
SET bound_agent_id = d.target_agent_id,
    bound_account_id = d.account_id,
    bound_counterparty_id = o.venue_id,
    bound_ors_id = d.target_ors_id,
    deployment_status = CASE
        WHEN d.status = 'ACTIVE' THEN 'ACTIVE'
        WHEN d.status = 'FAILED' THEN 'FAILED'
        WHEN d.status = 'STOPPED' THEN 'BOUND'
        ELSE 'BOUND'
    END,
    strategy_status = CASE WHEN s.status = 'ACTIVE' THEN 'VALIDATED' ELSE 'DRAFT' END
FROM (
    -- First deployment is the immutable binding. Later deployments may only
    -- reuse the same four-tuple or fail with 409.
    SELECT DISTINCT ON (strategy_id) strategy_id, target_agent_id, target_ors_id, account_id, status
    FROM strategy_deployments
    ORDER BY strategy_id, deployment_id ASC
) d
LEFT JOIN ors_instances o ON o.ors_id = d.target_ors_id
WHERE d.strategy_id = s.id AND d.target_agent_id IS NOT NULL;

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

UPDATE strategy_positions p
SET book_id = md5(p.strategy_id)::uuid,
    counterparty_id = COALESCE(p.counterparty_id, a.venue_id),
    exchange = COALESCE(NULLIF(p.exchange, 'SIM'), i.exchange, 'SIM')
FROM accounts a, instruments i
WHERE a.id = p.account_id AND i.id = p.instrument_id;

ALTER TABLE strategy_positions ALTER COLUMN book_id SET NOT NULL;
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

UPDATE orders o
SET book_id = CASE
        WHEN o.strategy_id IS NOT NULL THEN md5(o.strategy_id)::uuid
        ELSE (SELECT b.book_id FROM books b
              WHERE b.account_id = o.account_id AND b.book_type = 'MANUAL')
    END,
    counterparty_id = COALESCE(o.counterparty_id, o.venue_id, o.venue),
    exchange = COALESCE(o.exchange, (SELECT i.exchange FROM instruments i WHERE i.id = o.instrument_id)),
    deployment_id = COALESCE(o.deployment_id, (
        SELECT d.deployment_id FROM strategy_deployments d
        WHERE d.strategy_id = o.strategy_id
        ORDER BY d.deployment_id DESC LIMIT 1)),
    deployment_generation = COALESCE(o.deployment_generation, 0),
    environment = COALESCE(o.environment, 'SHADOW')
WHERE o.book_id IS NULL OR o.counterparty_id IS NULL OR o.exchange IS NULL;

ALTER TABLE orders ALTER COLUMN book_id SET NOT NULL;
ALTER TABLE orders ALTER COLUMN counterparty_id SET NOT NULL;
ALTER TABLE orders ALTER COLUMN exchange SET NOT NULL;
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

UPDATE trades t
SET book_id = o.book_id,
    strategy_id = o.strategy_id,
    counterparty_id = o.counterparty_id,
    exchange = o.exchange,
    deployment_id = o.deployment_id,
    deployment_generation = o.deployment_generation,
    ors_id = o.ors_id,
    fencing_token = o.fencing_token,
    route_id = o.route_id,
    order_epoch = o.order_epoch
FROM orders o
WHERE o.client_order_id = t.client_order_id
  AND (t.book_id IS NULL OR t.strategy_id IS NULL OR t.counterparty_id IS NULL OR t.exchange IS NULL);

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

-- Grant existing users access to current accounts in shadow for migration compatibility.
INSERT INTO user_account_permission (user_id, account_id, role)
SELECT u.id, a.id,
       CASE u.role WHEN 'admin' THEN 'ADMIN' WHEN 'trader' THEN 'TRADER' ELSE 'VIEWER' END
FROM users u CROSS JOIN accounts a
ON CONFLICT DO NOTHING;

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

COMMIT;
