-- The runtime report can arrive before the asynchronous trade replica.
CREATE TABLE IF NOT EXISTS option_fill_iv (
    account_id text NOT NULL,
    strategy_id text NOT NULL,
    client_order_id bigint NOT NULL,
    trade_id text NOT NULL,
    iv double precision NOT NULL CHECK (iv > 0 AND iv < 'Infinity'::float8),
    PRIMARY KEY (account_id, strategy_id, client_order_id, trade_id)
);
