-- t066: a trade id is unique per account and trading day, not globally.
--
-- CTP's TradeID restarts every trading day. P0-07 moved the trades primary key
-- to (account_id, trading_day, trade_id) and the trade writer inserts with
-- ON CONFLICT (account_id, trading_day, trade_id) DO NOTHING, but the older
-- global unique index on trade_id was never dropped: a TradeID that repeats on
-- a later day raises a unique violation instead of being stored.

DROP INDEX IF EXISTS uq_trades_trade_id;
