-- T030: keep strategy_pair_configs PAIR-private only.
-- Common execution/risk fields live in strategy_common_configs.

BEGIN;

-- Backfill common config for strategies that only have legacy pair columns.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_name = 'strategy_pair_configs' AND column_name = 'order_qty'
    ) THEN
        INSERT INTO strategy_common_configs
            (strategy_id, size, max_size, bid_size, ask_size, bid_max_size, ask_max_size,
             max_quote_level, supporting_orders, max_orders, max_traded_qty, cross_value,
             slop_ticks, max_open_orders, max_loss, upnl_loss, stop_loss,
             closeout_time, aggressive_flat_time, advanced_json)
        SELECT strategy_id,
               COALESCE(order_qty, 1),
               COALESCE((advanced_json->>'maxSize')::int, 16),
               COALESCE((advanced_json->>'bidSize')::int, 4),
               COALESCE((advanced_json->>'askSize')::int, 4),
               COALESCE((advanced_json->>'bidMaxSize')::int, 32),
               COALESCE((advanced_json->>'askMaxSize')::int, 32),
               COALESCE((advanced_json->>'maxQuoteLevel')::int, 3),
               COALESCE((advanced_json->>'supportingOrders')::int, 2),
               COALESCE((advanced_json->>'maxOrders')::int, 2),
               COALESCE((advanced_json->>'maxTradedQty')::int, 0),
               COALESCE((advanced_json->>'cross')::double precision, 3),
               COALESCE(slop_ticks, 0.5),
               COALESCE(max_open_orders, 2),
               COALESCE(max_loss, 0),
               COALESCE(upnl_loss, 0),
               COALESCE(stop_loss, 0),
               closeout_time,
               aggressive_flat_time,
               jsonb_strip_nulls(jsonb_build_object(
                   'fixSize', (advanced_json->>'fixSize')::double precision,
                   'oppQty', (advanced_json->>'oppQty')::double precision,
                   'pilFactor', (advanced_json->>'pilFactor')::double precision,
                   'absposThres', (advanced_json->>'absposThres')::double precision
               ))
        FROM strategy_pair_configs
        ON CONFLICT (strategy_id) DO NOTHING;
    END IF;
END $$;

-- Pair config keeps only PAIR-specific advanced keys.
UPDATE strategy_pair_configs
SET advanced_json = advanced_json
    - 'slopTicks' - 'maxSize' - 'bidSize' - 'askSize' - 'bidMaxSize' - 'askMaxSize'
    - 'maxQuoteLevel' - 'supportingOrders' - 'fixSize' - 'oppQty'
    - 'maxOrders' - 'maxTradedQty' - 'cross' - 'pilFactor' - 'absposThres'
    - 'upnlLoss' - 'stopLoss' - 'closeoutTime' - 'aggressiveFlatTime';

-- Common config keeps only common advanced keys.
UPDATE strategy_common_configs
SET advanced_json = advanced_json
    - 'beginPlace' - 'longPlace' - 'shortPlace'
    - 'beginRemove' - 'longRemove' - 'shortRemove'
    - 'hedgeThres' - 'hedgeSizeRatio'
    - 'hedgeTimeoutMillis' - 'cooldownMillis'
    - 'maxPairPosition' - 'maxOrderCount';

ALTER TABLE strategy_pair_configs
    DROP COLUMN IF EXISTS order_qty,
    DROP COLUMN IF EXISTS slop_ticks,
    DROP COLUMN IF EXISTS max_open_orders,
    DROP COLUMN IF EXISTS closeout_time,
    DROP COLUMN IF EXISTS aggressive_flat_time,
    DROP COLUMN IF EXISTS max_loss,
    DROP COLUMN IF EXISTS upnl_loss,
    DROP COLUMN IF EXISTS stop_loss;

COMMIT;
