CREATE TABLE IF NOT EXISTS instrument_settlement_prices (
    instrument_id  TEXT NOT NULL,
    trading_day    DATE NOT NULL,
    price          DOUBLE PRECISION NOT NULL,
    source         TEXT NOT NULL DEFAULT 'CTP',
    as_of          TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (instrument_id, trading_day)
);

CREATE INDEX IF NOT EXISTS idx_instrument_settlement_prices_day
    ON instrument_settlement_prices (trading_day);
