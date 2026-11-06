package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class StrategyExecutionService {
    private final JdbcTemplate jdbc;
    private final SimExchangeService simExchange;
    private final MarketDataBroadcaster broadcaster;
    private final boolean canaryEnabled;

    public StrategyExecutionService(JdbcTemplate jdbc, SimExchangeService simExchange,
                                    MarketDataBroadcaster broadcaster,
                                    @Value("${qf.strategy.canary:true}") boolean canaryEnabled) {
        this.jdbc = jdbc;
        this.simExchange = simExchange;
        this.broadcaster = broadcaster;
        this.canaryEnabled = canaryEnabled;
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
        var position = simExchange.position(instrumentId);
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
}
