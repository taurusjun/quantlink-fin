package com.quantlink.fin.control.market;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.List;
import java.util.Map;

@Service
public class StrategyExecutionService {
    private final JdbcTemplate jdbc;
    private final SimExchangeService simExchange;
    private final MarketDataBroadcaster broadcaster;
    private final ManualOrderPublisher orderPublisher;
    private final boolean canaryEnabled;
    private final int defaultMaxOpenOrders;
    private final int defaultMaxPosition;
    private final long orderTtlSeconds;

    public StrategyExecutionService(JdbcTemplate jdbc, SimExchangeService simExchange,
                                    MarketDataBroadcaster broadcaster,
                                    ManualOrderPublisher orderPublisher,
                                    @Value("${qf.strategy.canary:false}") boolean canaryEnabled,
                                    @Value("${qf.strategy.max-open-orders:20}") int defaultMaxOpenOrders,
                                    @Value("${qf.strategy.max-position:20}") int defaultMaxPosition,
                                    @Value("${qf.strategy.order-ttl-seconds:60}") long orderTtlSeconds) {
        this.jdbc = jdbc;
        this.simExchange = simExchange;
        this.broadcaster = broadcaster;
        this.orderPublisher = orderPublisher;
        this.canaryEnabled = canaryEnabled;
        this.defaultMaxOpenOrders = defaultMaxOpenOrders;
        this.defaultMaxPosition = defaultMaxPosition;
        this.orderTtlSeconds = orderTtlSeconds;
    }

    public boolean canaryEnabled() {
        return canaryEnabled && simExchange.enabled();
    }

    public Long submit(String strategyId, String accountId, String instrumentId,
                       String side, double price, int qty, String signal) {
        Boolean active = jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM strategies WHERE id = ? AND status = 'ACTIVE')
            """, Boolean.class, strategyId);
        if (!Boolean.TRUE.equals(active) || !canaryEnabled()) {
            return null;
        }
        int maxOpen = configInt(strategyId, "maxOpenOrders", defaultMaxOpenOrders);
        int maxPosition = configInt(strategyId, "maxPosition", defaultMaxPosition);
        long openOrders = jdbc.queryForObject("""
            SELECT count(*) FROM orders
            WHERE strategy_id = ? AND status IN ('NEW', 'OPEN', 'PARTIAL', 'CANCEL_REQUESTED')
            """, Long.class, strategyId);
        int signedQty = "B".equalsIgnoreCase(side) ? qty : -qty;
        int net = jdbc.queryForObject("""
            SELECT COALESCE(SUM(CASE WHEN t.side = 'B' THEN t.qty ELSE -t.qty END), 0)
            FROM trades t JOIN orders o ON o.client_order_id = t.client_order_id
            WHERE o.strategy_id = ?
            """, Integer.class, strategyId);
        if (openOrders >= maxOpen) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"max-open-orders\"}");
            return null;
        }
        if (Math.abs(net + signedQty) > maxPosition) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"max-position\"}");
            return null;
        }
        Long id = jdbc.queryForObject(
            "SELECT COALESCE(MAX(client_order_id), 900000000) + 1 FROM orders", Long.class);
        jdbc.update("""
            INSERT INTO orders (client_order_id, account_id, instrument_id, side, offset_flag,
                                price, qty, filled_qty, status, source, venue, strategy_id)
            VALUES (?, ?, ?, ?, 'OPEN', ?, ?, 0, 'NEW', 'strategy', 'SIM', ?)
            """, id, accountId, instrumentId, side, price, qty, strategyId);
        SimExchangeService.Result result = simExchange.submit(
            accountId, instrumentId, side, price, qty);
        jdbc.update("UPDATE orders SET status = ?, filled_qty = ? WHERE client_order_id = ?",
            result.status(), result.filledQty(), id);
        int fillIndex = 0;
        for (SimExchangeService.FillView fill : result.fills()) {
            jdbc.update("""
                INSERT INTO trades (trade_id, client_order_id, instrument_id, side, price, qty, fee)
                VALUES (?, ?, ?, ?, ?, ?, 0)
                """, "STR-" + id + "-" + (++fillIndex), id, instrumentId,
                fill.side(), fill.price(), fill.qty());
        }
        var position = simExchange.position(accountId, instrumentId);
        jdbc.update("""
            INSERT INTO positions (account_id, instrument_id, long_qty, short_qty, avg_price, updated_at)
            VALUES (?, ?, ?, ?, ?, now())
            ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                long_qty = EXCLUDED.long_qty, short_qty = EXCLUDED.short_qty,
                avg_price = EXCLUDED.avg_price, updated_at = now()
            """, accountId, instrumentId, Math.max(0, position.netQty()),
            Math.max(0, -position.netQty()), position.avgPrice());
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES ('strategy-engine', 'CANARY_ORDER', ?, ?::jsonb)
            """, strategyId, "{\"clientOrderId\":" + id + ",\"signal\":\"" + signal + "\"}");
        broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"" + strategyId + "\",\"reason\":\"order\"}");
        return id;
    }

    private int configInt(String strategyId, String key, int fallback) {
        try {
            Integer value = jdbc.queryForObject("""
                SELECT (config_json->'quoting'->>?)::int
                FROM strategies WHERE id = ?
                """, Integer.class, key, strategyId);
            return value == null ? fallback : value;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    @Scheduled(fixedDelay = 5000)
    public void expireStaleOrders() {
        List<Map<String, Object>> stale = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id, venue
            FROM orders
            WHERE strategy_id IS NOT NULL
              AND status IN ('NEW', 'OPEN', 'PARTIAL')
              AND created_at < now() - (? * interval '1 second')
            ORDER BY client_order_id
            LIMIT 100
            """, orderTtlSeconds);
        for (Map<String, Object> row : stale) {
            long clientOrderId = ((Number) row.get("client_order_id")).longValue();
            String venue = String.valueOf(row.get("venue"));
            if ("SIM".equals(venue) || "SIMLOCAL".equals(venue)) {
                jdbc.update("UPDATE orders SET status = 'CANCELED' WHERE client_order_id = ?", clientOrderId);
            } else {
                ManualOrderPublisher.Result result = orderPublisher.publishCancel(
                    clientOrderId, String.valueOf(row.get("account_id")), String.valueOf(row.get("instrument_id")));
                jdbc.update("UPDATE orders SET status = ? WHERE client_order_id = ?",
                    result.published() ? "CANCEL_REQUESTED" : "CANCEL_FAILED", clientOrderId);
            }
        }
        if (!stale.isEmpty()) {
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"reason\":\"ttl-cancel\"}");
        }
    }
}
