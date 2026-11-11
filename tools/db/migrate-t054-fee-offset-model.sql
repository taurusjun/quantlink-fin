-- CTP commission rates are expressed by offset (open/close/close-today),
-- not by buy/sell. Keep the legacy columns for historical data, but make the
-- offset-aware columns authoritative for execution fees.
ALTER TABLE instrument_fees
    ADD COLUMN IF NOT EXISTS fee_money_open DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS fee_money_close DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS fee_money_close_today DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS fee_volume_open DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS fee_volume_close DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS fee_volume_close_today DOUBLE PRECISION;

UPDATE instrument_fees
SET fee_money_open = fee_money_buy,
    fee_money_close = fee_money_sell,
    fee_money_close_today = fee_money_sell,
    fee_volume_open = fee_volume_buy,
    fee_volume_close = fee_volume_sell,
    fee_volume_close_today = fee_volume_sell
WHERE fee_money_open IS NULL
   OR fee_money_close IS NULL
   OR fee_money_close_today IS NULL
   OR fee_volume_open IS NULL
   OR fee_volume_close IS NULL
   OR fee_volume_close_today IS NULL;

ALTER TABLE instrument_fees
    ALTER COLUMN fee_money_open SET DEFAULT 0,
    ALTER COLUMN fee_money_close SET DEFAULT 0,
    ALTER COLUMN fee_money_close_today SET DEFAULT 0,
    ALTER COLUMN fee_volume_open SET DEFAULT 0,
    ALTER COLUMN fee_volume_close SET DEFAULT 0,
    ALTER COLUMN fee_volume_close_today SET DEFAULT 0;

ALTER TABLE instrument_fees
    ALTER COLUMN fee_money_open SET NOT NULL,
    ALTER COLUMN fee_money_close SET NOT NULL,
    ALTER COLUMN fee_money_close_today SET NOT NULL,
    ALTER COLUMN fee_volume_open SET NOT NULL,
    ALTER COLUMN fee_volume_close SET NOT NULL,
    ALTER COLUMN fee_volume_close_today SET NOT NULL;
