-- T031: global common config defaults + per-strategy overrides.
-- strategy_common_configs remains the override table.
-- A missing row means the strategy inherits common_config_defaults.

BEGIN;

CREATE TABLE IF NOT EXISTS common_config_defaults (
    config_key           TEXT PRIMARY KEY,
    size                 INTEGER NOT NULL DEFAULT 1,
    max_size             INTEGER NOT NULL DEFAULT 16,
    bid_size             INTEGER NOT NULL DEFAULT 4,
    ask_size             INTEGER NOT NULL DEFAULT 4,
    bid_max_size         INTEGER NOT NULL DEFAULT 32,
    ask_max_size         INTEGER NOT NULL DEFAULT 32,
    max_quote_level      INTEGER NOT NULL DEFAULT 3,
    supporting_orders    INTEGER NOT NULL DEFAULT 2,
    max_orders           INTEGER NOT NULL DEFAULT 2,
    max_traded_qty       INTEGER NOT NULL DEFAULT 0,
    cross_value          DOUBLE PRECISION NOT NULL DEFAULT 3,
    slop_ticks           DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    max_open_orders      INTEGER NOT NULL DEFAULT 2,
    max_loss             DOUBLE PRECISION NOT NULL DEFAULT 0,
    upnl_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    stop_loss            DOUBLE PRECISION NOT NULL DEFAULT 0,
    closeout_time        TIME,
    aggressive_flat_time TIME,
    advanced_json        JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO common_config_defaults
    (config_key, size, max_size, bid_size, ask_size, bid_max_size, ask_max_size,
     max_quote_level, supporting_orders, max_orders, max_traded_qty, cross_value,
     slop_ticks, max_open_orders, max_loss, upnl_loss, stop_loss,
     closeout_time, aggressive_flat_time, advanced_json)
VALUES
    ('global', 1, 16, 4, 4, 32, 32, 3, 2, 2, 0, 3,
     0.5, 2, 0, 0, 0, '14:57', '14:59',
     '{"fixSize":1,"oppQty":1000,"pilFactor":0,"absposThres":0}'::jsonb)
ON CONFLICT (config_key) DO NOTHING;

COMMIT;
