CREATE DATABASE IF NOT EXISTS quantlink_fin;

CREATE TABLE IF NOT EXISTS quantlink_fin.market_data_ticks
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    instrument_id   LowCardinality(String),
    last_price      Float64,
    volume          Int64,
    open_interest   Float64,
    synthetic       UInt8,
    bid1            Float64,
    bid1_qty        Int32,
    ask1            Float64,
    ask1_qty        Int32,
    source          LowCardinality(String)
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (instrument_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.order_events
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    client_order_id UInt64,
    account_id      LowCardinality(String),
    instrument_id   LowCardinality(String),
    side            LowCardinality(String),
    order_type      LowCardinality(String),
    status          LowCardinality(String),
    price           Float64,
    qty             Int32,
    filled_qty      Int32,
    reason          String,
    source          LowCardinality(String)
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (instrument_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.trade_events
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    trade_id        String,
    client_order_id UInt64,
    instrument_id   LowCardinality(String),
    side            LowCardinality(String),
    price           Float64,
    qty             Int32,
    source          LowCardinality(String)
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (instrument_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.strategy_metrics
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    strategy_id     LowCardinality(String),
    metric          LowCardinality(String),
    value           Float64,
    tags            Map(String, String)
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (strategy_id, metric, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.gateway_health
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    gateway_id      LowCardinality(String),
    state           LowCardinality(String),
    last_tick_age_ms UInt32,
    queue_depth     UInt32,
    message         String
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (gateway_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.account_snapshots
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    account_id      LowCardinality(String),
    balance         Float64,
    available       Float64,
    margin          Float64,
    commission      Float64
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (account_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;

CREATE TABLE IF NOT EXISTS quantlink_fin.position_snapshots
(
    ts              DateTime64(9, 'Asia/Shanghai'),
    account_id      LowCardinality(String),
    instrument_id   LowCardinality(String),
    long_qty        Int32,
    short_qty       Int32,
    avg_price       Float64
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(ts)
ORDER BY (account_id, instrument_id, ts)
TTL toDateTime(ts) + INTERVAL 366 DAY;
