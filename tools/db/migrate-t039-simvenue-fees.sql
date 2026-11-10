-- T-030 SimVenue test-account fee bootstrap.
-- SimVenue is a shadow execution venue; a missing fee table must not be the
-- reason a fill is dropped by the control-plane execution ledger. Production
-- CTP accounts still require explicit fee configuration.

BEGIN;
INSERT INTO instrument_fees
    (account_id, instrument_id, exchange,
     fee_money_buy, fee_money_sell, fee_volume_buy, fee_volume_sell, multiplier)
SELECT 'SIMVENUE-001', i.id, COALESCE(i.exchange, ''),
       0, 0, 0, 0, COALESCE(i.multiplier, 1)
FROM instruments i
WHERE i.active = TRUE
ON CONFLICT (account_id, instrument_id) DO NOTHING;
COMMIT;
