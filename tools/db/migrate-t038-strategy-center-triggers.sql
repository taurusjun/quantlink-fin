-- T-030 Strategy Center V2: attribution fallbacks and invariants.
-- Explicit attribution is preferred. These triggers only prevent legacy or
-- rollout-era producers from creating unattributed NOT NULL rows silently;
-- external/unknown flow goes to UNASSIGNED, never to a strategy book.

BEGIN;

CREATE OR REPLACE FUNCTION t030_fill_order_attribution() RETURNS trigger AS $$
DECLARE
    v_cp TEXT;
    v_ex TEXT;
    v_book UUID;
    v_type TEXT;
BEGIN
    IF NEW.counterparty_id IS NULL THEN
        SELECT venue_id INTO v_cp FROM accounts WHERE id = NEW.account_id;
        NEW.counterparty_id := v_cp;
    END IF;
    IF NEW.exchange IS NULL THEN
        SELECT exchange INTO v_ex FROM instruments WHERE id = NEW.instrument_id;
        NEW.exchange := COALESCE(v_ex, 'SIM');
    END IF;

    IF NEW.book_id IS NULL THEN
        IF NEW.strategy_id IS NOT NULL AND NEW.strategy_id <> '' THEN
            v_type := 'STRATEGY';
            INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
            VALUES (md5(NEW.strategy_id)::uuid, 'STRATEGY', NEW.account_id,
                    NEW.counterparty_id, NEW.strategy_id)
            ON CONFLICT (book_id) DO NOTHING;
            SELECT book_id INTO v_book FROM books WHERE book_id = md5(NEW.strategy_id)::uuid;
        ELSIF COALESCE(NEW.source, '') IN ('manual', 'manual_order') THEN
            v_type := 'MANUAL';
            SELECT book_id INTO v_book FROM books
            WHERE account_id = NEW.account_id AND book_type = 'MANUAL';
        ELSE
            v_type := 'UNASSIGNED';
            SELECT book_id INTO v_book FROM books
            WHERE account_id = NEW.account_id AND book_type = 'UNASSIGNED';
        END IF;
        IF v_book IS NULL THEN
            RAISE EXCEPTION 'T030_BOOK_MISSING account=% type=%', NEW.account_id, v_type;
        END IF;
        NEW.book_id := v_book;
    END IF;
    IF NEW.counterparty_id IS NULL OR NEW.exchange IS NULL THEN
        RAISE EXCEPTION 'T030_CONTEXT_MISSING account=% instrument=%',
            NEW.account_id, NEW.instrument_id;
    END IF;
    NEW.last_update_ors_id := COALESCE(NEW.ors_id, NEW.last_update_ors_id);
    NEW.last_update_fencing_token := COALESCE(NEW.fencing_token, NEW.last_update_fencing_token);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_t030_orders_attribution ON orders;
CREATE TRIGGER trg_t030_orders_attribution
    BEFORE INSERT ON orders
    FOR EACH ROW EXECUTE FUNCTION t030_fill_order_attribution();

CREATE OR REPLACE FUNCTION t030_fill_trade_attribution() RETURNS trigger AS $$
DECLARE
    v_cp TEXT;
    v_ex TEXT;
    v_order orders%ROWTYPE;
    v_book UUID;
    v_found BOOLEAN;
BEGIN
    IF NEW.counterparty_id IS NULL THEN
        SELECT venue_id INTO v_cp FROM accounts WHERE id = NEW.account_id;
        NEW.counterparty_id := COALESCE(v_cp, 'SIMLOCAL');
    END IF;
    IF NEW.exchange IS NULL THEN
        SELECT exchange INTO v_ex FROM instruments WHERE id = NEW.instrument_id;
        NEW.exchange := COALESCE(v_ex, 'SIM');
    END IF;

    IF NEW.book_id IS NULL THEN
        SELECT * INTO v_order FROM orders WHERE client_order_id = NEW.client_order_id;
        v_found := FOUND;
        IF v_found THEN
            NEW.book_id := v_order.book_id;
            NEW.strategy_id := COALESCE(NEW.strategy_id, v_order.strategy_id);
            NEW.counterparty_id := COALESCE(NEW.counterparty_id, v_order.counterparty_id);
            NEW.exchange := COALESCE(NEW.exchange, v_order.exchange);
            NEW.deployment_id := COALESCE(NEW.deployment_id, v_order.deployment_id);
            NEW.deployment_generation := COALESCE(NEW.deployment_generation,
                v_order.deployment_generation);
            NEW.ors_id := COALESCE(NEW.ors_id, v_order.ors_id);
            NEW.fencing_token := COALESCE(NEW.fencing_token, v_order.fencing_token);
            NEW.route_id := COALESCE(NEW.route_id, v_order.route_id);
            NEW.order_epoch := COALESCE(NEW.order_epoch, v_order.order_epoch);
        ELSE
            SELECT book_id INTO v_book FROM books
            WHERE account_id = NEW.account_id AND book_type = 'UNASSIGNED';
            NEW.book_id := v_book;
            INSERT INTO unassigned_trade
                (trade_id, client_order_id, account_id, counterparty_id, exchange,
                 instrument_id, side, price, qty, source)
            VALUES (NEW.trade_id, NEW.client_order_id, NEW.account_id, NEW.counterparty_id,
                    NEW.exchange, NEW.instrument_id, NEW.side, NEW.price, NEW.qty, 'EXTERNAL')
            ON CONFLICT (trade_id) DO NOTHING;
        END IF;
    END IF;
    IF NEW.book_id IS NULL THEN
        RAISE EXCEPTION 'T030_TRADE_BOOK_MISSING account=% trade=%',
            NEW.account_id, NEW.trade_id;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_t030_trades_attribution ON trades;
CREATE TRIGGER trg_t030_trades_attribution
    BEFORE INSERT ON trades
    FOR EACH ROW EXECUTE FUNCTION t030_fill_trade_attribution();

COMMIT;
