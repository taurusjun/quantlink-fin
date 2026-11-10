-- Post-migration validation. Must return zero rows for the error queries.
SELECT 'orders_null_book' AS check, count(*) AS failures
FROM orders WHERE book_id IS NULL
UNION ALL
SELECT 'orders_null_counterparty', count(*) FROM orders WHERE counterparty_id IS NULL
UNION ALL
SELECT 'orders_null_exchange', count(*) FROM orders WHERE exchange IS NULL
UNION ALL
SELECT 'trades_null_book', count(*) FROM trades WHERE book_id IS NULL
UNION ALL
SELECT 'trades_null_counterparty', count(*) FROM trades WHERE counterparty_id IS NULL
UNION ALL
SELECT 'trades_null_exchange', count(*) FROM trades WHERE exchange IS NULL
UNION ALL
SELECT 'strategy_positions_null_book', count(*) FROM strategy_positions WHERE book_id IS NULL
UNION ALL
SELECT 'strategy_positions_null_counterparty', count(*) FROM strategy_positions WHERE counterparty_id IS NULL
UNION ALL
SELECT 'orphan_strategy_book', count(*)
FROM strategies s
LEFT JOIN books b ON b.book_type = 'STRATEGY' AND b.display_name = s.id
WHERE s.bound_account_id IS NOT NULL AND b.book_id IS NULL;

DO $validation$
BEGIN
    IF EXISTS (SELECT 1 FROM orders WHERE book_id IS NULL OR counterparty_id IS NULL OR exchange IS NULL)
       OR EXISTS (SELECT 1 FROM trades WHERE book_id IS NULL OR counterparty_id IS NULL OR exchange IS NULL)
       OR EXISTS (SELECT 1 FROM strategy_positions WHERE book_id IS NULL OR counterparty_id IS NULL) THEN
        RAISE EXCEPTION 'T-046 validation failed: null attribution remains';
    END IF;
END
$validation$;
