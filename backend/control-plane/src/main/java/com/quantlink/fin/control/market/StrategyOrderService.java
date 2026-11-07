package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.api.CommonConfigStore;
import com.quantlink.fin.control.execution.ExecutionOffsetPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Order entry used by standalone strategy processes. Strategies submit a
 * semantic order intent; this service resolves the active ORS/account, checks
 * risk, and routes to SimLocal or the CTP adapter exactly like manual orders.
 */
@Service
public class StrategyOrderService {
    public record Request(
        String strategyId,
        String orsId,
        String accountId,
        String instrumentId,
        String side,
        double price,
        int qty,
        String offset,
        String timeInForce,
        String signal
    ) {
    }

    private final JdbcTemplate jdbc;
    private final SimExchangeService simExchange;
    private final ManualOrderPublisher orderPublisher;
    private final CommonConfigStore commonConfigStore;

    public StrategyOrderService(JdbcTemplate jdbc, SimExchangeService simExchange,
                                ManualOrderPublisher orderPublisher,
                                CommonConfigStore commonConfigStore) {
        this.jdbc = jdbc;
        this.simExchange = simExchange;
        this.orderPublisher = orderPublisher;
        this.commonConfigStore = commonConfigStore;
    }

    public Map<String, Object> submit(Request request, Principal principal) {
        if (request.strategyId() == null || request.strategyId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId is required");
        }
        if (request.instrumentId() == null || request.instrumentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instrumentId is required");
        }
        if (request.qty() <= 0 || request.price() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "price and qty must be positive");
        }
        String side = request.side() == null ? "" : request.side().toUpperCase();
        if (!"B".equals(side) && !"S".equals(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "side must be B or S");
        }
        Boolean strategyActive = jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM strategies WHERE id = ? AND status = 'ACTIVE')
            """, Boolean.class, request.strategyId());
        if (!Boolean.TRUE.equals(strategyActive)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not ACTIVE: " + request.strategyId());
        }

        Map<String, Object> ors = resolveOrs(request);
        String orsId = String.valueOf(ors.get("ors_id"));
        String accountId = String.valueOf(ors.get("account_id"));
        String venueId = String.valueOf(ors.get("venue_id"));
        String venueType = String.valueOf(ors.get("venue_type"));
        if (request.accountId() != null && !request.accountId().isBlank()
            && !request.accountId().equals(accountId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "account does not match active ORS: " + request.accountId() + " != " + accountId);
        }

        Map<String, Object> instrument = requireInstrument(request.instrumentId());
        String exchange = String.valueOf(instrument.get("exchange"));
        double tick = ((Number) instrument.get("tick_size")).doubleValue();
        int lot = ((Number) instrument.get("lot_size")).intValue();
        if (tick > 0) {
            double remainder = Math.abs(request.price() - Math.round(request.price() / tick) * tick);
            if (remainder > tick / 100.0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "price is not a multiple of tick size " + tick);
            }
        }
        if (lot > 0 && request.qty() % lot != 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "qty must be a multiple of lot size " + lot);
        }

        Map<String, Object> position = currentPosition(accountId, request.instrumentId());
        ExecutionOffsetPolicy.Resolution resolution = ExecutionOffsetPolicy.resolve(
            exchange, request.offset(), side, request.qty(),
            intValue(position.get("today_long")), intValue(position.get("today_short")),
            intValue(position.get("yesterday_long")), intValue(position.get("yesterday_short")));
        if (!resolution.allowed()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, resolution.reason());
        }

        Map<String, Object> common = commonConfigStore.effective(request.strategyId());
        int maxOpen = intConfig(common.get("max_open_orders"), 20);
        int maxPosition = configInt(request.strategyId(), "maxPosition", 20);
        Long openOrders = jdbc.queryForObject("""
            SELECT count(*) FROM orders
            WHERE strategy_id = ? AND status IN ('NEW','OPEN','PARTIAL','CANCEL_REQUESTED','SENT')
            """, Long.class, request.strategyId());
        if (openOrders != null && openOrders >= maxOpen) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy max open orders reached: " + openOrders);
        }
        int signedQty = "B".equals(side) ? request.qty() : -request.qty();
        int net = jdbc.queryForObject("""
            SELECT COALESCE(SUM(CASE WHEN t.side = 'B' THEN t.qty ELSE -t.qty END), 0)
            FROM trades t JOIN orders o ON o.client_order_id = t.client_order_id
            WHERE o.strategy_id = ?
            """, Integer.class, request.strategyId());
        if (Math.abs(net + signedQty) > maxPosition) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy max position reached: " + (net + signedQty));
        }

        double maxLoss = numberConfig(common.get("max_loss"), 0);
        if (maxLoss > 0) {
            Double pnl = jdbc.queryForObject("""
                SELECT pnl FROM strategy_daily_state WHERE strategy_id = ?
                """, Double.class, request.strategyId());
            if (pnl != null && pnl <= -maxLoss) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "strategy max loss reached: " + pnl);
            }
        }

        String reduceOnly = jdbc.queryForObject(
            "SELECT value FROM system_state WHERE key = 'reduce_only'", String.class);
        if ("true".equalsIgnoreCase(reduceOnly) && "OPEN".equals(resolution.offset())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "system is in reduce-only mode");
        }

        // Strategies may re-emit the same quote/hedge intent on every tick. Do
        // not create a second working order for the same strategy, instrument,
        // side and price; return the existing order instead.
        List<Map<String, Object>> duplicate = jdbc.queryForList("""
            SELECT client_order_id, status, filled_qty
            FROM orders
            WHERE strategy_id = ? AND instrument_id = ? AND side = ? AND price = ?
              AND status IN ('NEW','OPEN','PARTIAL','CANCEL_REQUESTED','SENT')
            ORDER BY client_order_id DESC LIMIT 1
            """, request.strategyId(), request.instrumentId(), side, request.price());
        if (!duplicate.isEmpty()) {
            Map<String, Object> existing = duplicate.get(0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("clientOrderId", existing.get("client_order_id"));
            out.put("strategyId", request.strategyId());
            out.put("orsId", orsId);
            out.put("accountId", accountId);
            out.put("venue", venueId);
            out.put("offset", resolution.offset());
            out.put("status", existing.get("status"));
            out.put("filledQty", existing.get("filled_qty"));
            out.put("duplicate", true);
            return out;
        }

        Long nextId = jdbc.queryForObject(
            "SELECT COALESCE(MAX(client_order_id), 900000000) + 1 FROM orders", Long.class);
        jdbc.update("""
            INSERT INTO orders (client_order_id, account_id, instrument_id, side, offset_flag,
                                price, qty, filled_qty, status, source, venue, strategy_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, 0, 'NEW', 'strategy', ?, ?)
            """, nextId, accountId, request.instrumentId(), side, resolution.offset(),
            request.price(), request.qty(), venueId, request.strategyId());

        boolean simVenue = "SIM".equals(venueType) || "SIMLOCAL".equals(venueId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clientOrderId", nextId);
        out.put("strategyId", request.strategyId());
        out.put("orsId", orsId);
        out.put("accountId", accountId);
        out.put("venue", venueId);
        out.put("offset", resolution.offset());

        if (simVenue) {
            SimExchangeService.Result result = simExchange.submit(
                accountId, request.instrumentId(), side, request.price(), request.qty());
            jdbc.update("UPDATE orders SET status = ?, filled_qty = ? WHERE client_order_id = ?",
                result.status(), result.filledQty(), nextId);
            int fillIndex = 0;
            for (SimExchangeService.FillView fill : result.fills()) {
                jdbc.update("""
                    INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
                    VALUES (?, ?, ?, ?, ?, ?, 0)
                    """, "STR-" + nextId + "-" + (++fillIndex), nextId,
                    request.instrumentId(), fill.side(), fill.price(), fill.qty());
                simExchange.applyFillPosition(accountId, request.instrumentId(),
                    side, resolution.offset(), fill.qty());
            }
            out.put("status", result.status());
            out.put("filledQty", result.filledQty());
            out.put("aeronPublished", false);
        } else {
            if (!orderPublisher.connected()) {
                jdbc.update("UPDATE orders SET status = 'SEND_FAILED' WHERE client_order_id = ?", nextId);
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "CTP Adapter Aeron bridge not connected for " + venueId);
            }
            ManualOrderPublisher.Result published = orderPublisher.publish(
                nextId, accountId, request.instrumentId(), side,
                resolution.offset(), request.price(), request.qty(),
                request.timeInForce());
            jdbc.update("UPDATE orders SET status = ? WHERE client_order_id = ?",
                published.published() ? "NEW" : "SEND_FAILED", nextId);
            out.put("status", published.published() ? "NEW" : "SEND_FAILED");
            out.put("filledQty", 0);
            out.put("aeronPublished", published.published());
        }

        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, 'STRATEGY_ORDER', ?, ?::jsonb)
            """, principal == null ? "runtime-runner" : principal.getName(),
            request.strategyId(), "{\"clientOrderId\":" + nextId
                + ",\"instrument\":\"" + escape(request.instrumentId())
                + "\",\"side\":\"" + side + "\",\"signal\":\"" + escape(request.signal()) + "\"}");
        return out;
    }

    private Map<String, Object> resolveOrs(Request request) {
        List<Map<String, Object>> rows;
        if (request.orsId() != null && !request.orsId().isBlank()) {
            rows = jdbc.queryForList("""
                SELECT o.ors_id, o.account_id, o.venue_id, v.venue_type
                FROM ors_instances o LEFT JOIN venue_configs v ON v.id = o.venue_id
                WHERE o.ors_id = ? AND o.status = 'RUNNING'
                """, request.orsId());
        } else if (request.accountId() != null && !request.accountId().isBlank()) {
            rows = jdbc.queryForList("""
                SELECT o.ors_id, o.account_id, o.venue_id, v.venue_type
                FROM ors_instances o LEFT JOIN venue_configs v ON v.id = o.venue_id
                WHERE o.account_id = ? AND o.status = 'RUNNING'
                """, request.accountId());
        } else {
            rows = List.of();
        }
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "no RUNNING ORS for strategy order");
        }
        return rows.get(0);
    }

    private Map<String, Object> requireInstrument(String instrumentId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT id, exchange, tick_size, lot_size, active
            FROM instruments WHERE id = ?
            """, instrumentId);
        if (rows.isEmpty() || !Boolean.TRUE.equals(rows.get(0).get("active"))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "unknown or inactive instrument: " + instrumentId);
        }
        return rows.get(0);
    }

    private Map<String, Object> currentPosition(String accountId, String instrumentId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT COALESCE(today_long, 0) AS today_long, COALESCE(today_short, 0) AS today_short,
                   COALESCE(yesterday_long, 0) AS yesterday_long,
                   COALESCE(yesterday_short, 0) AS yesterday_short
            FROM positions WHERE account_id = ? AND instrument_id = ?
            """, accountId, instrumentId);
        if (rows.isEmpty()) {
            return Map.of("today_long", 0, "today_short", 0,
                "yesterday_long", 0, "yesterday_short", 0);
        }
        return rows.get(0);
    }

    private static int intConfig(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static double numberConfig(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private int configInt(String strategyId, String key, int fallback) {
        try {
            Integer value = jdbc.queryForObject("""
                SELECT (config_json->'quoting'->>?)::int FROM strategies WHERE id = ?
                """, Integer.class, key, strategyId);
            return value == null ? fallback : value;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static int intValue(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
