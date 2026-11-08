package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyViewMapper;
import com.quantlink.fin.control.market.ScopedReconciliationService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strategy-centric read model. Orders carry strategy_id, so a strategy view can
 * show its own indicators, orders, fills and net positions without inventing
 * attribution at read time.
 */
@RestController
@RequestMapping("/api/v1/strategies")
public class StrategyViewController {
    private static final String[] STRATEGY_COLUMNS = {
        "id", "name", "strategy_type", "status", "version", "config_json", "target",
        "deployment_status", "deployment_id", "target_ors_id", "created_at"
    };
    private static final String[] INDICATOR_COLUMNS = {
        "id", "name", "indicator_type", "symbol", "unit", "color",
        "warning_threshold", "critical_threshold", "value", "status", "message", "value_ts"
    };
    private static final String[] ORDER_COLUMNS = {
        "client_order_id", "instrument_id", "side", "price", "qty", "filled_qty", "status",
        "venue", "created_at"
    };
    private static final String[] TRADE_COLUMNS = {
        "trade_id", "client_order_id", "instrument_id", "side", "price", "qty", "created_at"
    };
    private static final String[] SHADOW_ORDER_COLUMNS = {
        "id", "instrument_id", "side", "price", "qty", "signal", "status", "created_at"
    };
    private static final String[] PAIR_COLUMNS = {
        "strategy_id", "ors_id", "state_json", "updated_at"
    };

    private final StrategyViewMapper mapper;
    private final ScopedReconciliationService reconciliation;

    public StrategyViewController(StrategyViewMapper mapper,
                                  ScopedReconciliationService reconciliation) {
        this.mapper = mapper;
        this.reconciliation = reconciliation;
    }

    @GetMapping("/{id}/view")
    public Map<String, Object> view(@PathVariable String id,
                                    @RequestParam(defaultValue = "1") int orderPage,
                                    @RequestParam(defaultValue = "20") int orderSize,
                                    @RequestParam(defaultValue = "1") int tradePage,
                                    @RequestParam(defaultValue = "20") int tradeSize) {
        Map<String, Object> strategy = mapper.findStrategy(id);
        if (strategy == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + id);
        }
        strategy = withResponseColumns(strategy, STRATEGY_COLUMNS);

        List<Map<String, Object>> indicators = withResponseColumns(
            mapper.listIndicators(id), INDICATOR_COLUMNS);

        List<Map<String, Object>> orders = withResponseColumns(
            mapper.pageOrders(id, Math.max(1, Math.min(orderSize, 100)),
                (Math.max(1, orderPage) - 1) * Math.max(1, Math.min(orderSize, 100))),
            ORDER_COLUMNS);

        List<Map<String, Object>> trades = withResponseColumns(
            mapper.pageTrades(id, Math.max(1, Math.min(tradeSize, 100)),
                (Math.max(1, tradePage) - 1) * Math.max(1, Math.min(tradeSize, 100))),
            TRADE_COLUMNS);

        List<Map<String, Object>> shadowOrders = withResponseColumns(
            mapper.latestShadowOrders(id), SHADOW_ORDER_COLUMNS);

        Map<String, Object> stats = stats(id, indicators.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strategy", strategy);
        result.put("stats", stats);
        ScopedReconciliationService.State reconciliationState = reconciliation.check(id);
        Map<String, Object> reconciliationView = new LinkedHashMap<>();
        reconciliationView.put("scope", "STRATEGY");
        reconciliationView.put("passed", reconciliationState.passed());
        reconciliationView.put("issues", reconciliationState.issues());
        reconciliationView.put("lastSuccessAt", reconciliationState.lastSuccessAt());
        reconciliationView.put("consecutiveFailures", reconciliationState.consecutiveFailures());
        result.put("reconciliation", reconciliationView);
        result.put("indicators", indicators);
        result.put("orders", orders);
        result.put("trades", trades);
        result.put("shadowOrders", shadowOrders);
        if ("futures_pair".equals(String.valueOf(strategy.get("strategy_type")))) {
            List<Map<String, Object>> pair = withResponseColumns(
                mapper.findPairState(id), PAIR_COLUMNS);
            result.put("pair", pair.isEmpty()
                ? Map.of("strategyId", id, "stateJson", "{}", "updatedAt", "")
                : pair.get(0));
        }
        result.put("orderPage", Math.max(1, orderPage));
        result.put("orderSize", Math.max(1, Math.min(orderSize, 100)));
        result.put("tradePage", Math.max(1, tradePage));
        result.put("tradeSize", Math.max(1, Math.min(tradeSize, 100)));
        return result;
    }

    private Map<String, Object> stats(String strategyId, int indicatorCount) {
        List<Map<String, Object>> allTrades = mapper.listTradesForStats(strategyId);

        Map<String, PositionState> positions = new LinkedHashMap<>();
        double realized = 0;
        double fees = 0;
        for (Map<String, Object> trade : allTrades) {
            String instrument = String.valueOf(trade.get("instrument_id"));
            String side = String.valueOf(trade.get("side"));
            double price = ((Number) trade.get("price")).doubleValue();
            int qty = ((Number) trade.get("qty")).intValue();
            double multiplier = ((Number) trade.get("multiplier")).doubleValue();
            fees += trade.get("fee") == null ? 0 : ((Number) trade.get("fee")).doubleValue();
            PositionState state = positions.computeIfAbsent(instrument, ignored -> new PositionState());
            int remaining = qty;
            if ("B".equals(side)) {
                int close = (int) Math.min(remaining, state.shortQty);
                if (close > 0) {
                    realized += (state.shortAvg - price) * close * multiplier;
                    state.shortQty -= close;
                    remaining -= close;
                }
                if (remaining > 0) {
                    state.longAvg = state.longQty == 0 ? price
                        : (state.longAvg * state.longQty + price * remaining) / (state.longQty + remaining);
                    state.longQty += remaining;
                }
            } else {
                int close = (int) Math.min(remaining, state.longQty);
                if (close > 0) {
                    realized += (price - state.longAvg) * close * multiplier;
                    state.longQty -= close;
                    remaining -= close;
                }
                if (remaining > 0) {
                    state.shortAvg = state.shortQty == 0 ? price
                        : (state.shortAvg * state.shortQty + price * remaining) / (state.shortQty + remaining);
                    state.shortQty += remaining;
                }
            }
        }

        List<Map<String, Object>> netPositions = new ArrayList<>();
        for (Map.Entry<String, PositionState> entry : positions.entrySet()) {
            PositionState state = entry.getValue();
            double net = state.longQty - state.shortQty;
            if (Math.abs(net) < 0.000001) continue;
            netPositions.add(Map.of(
                "instrumentId", entry.getKey(),
                "netQty", net,
                "longQty", state.longQty,
                "shortQty", state.shortQty,
                "avgPrice", net > 0 ? state.longAvg : state.shortAvg
            ));
        }

        Map<String, Object> counts = mapper.statsCounts(strategyId);
        long orderCount = ((Number) counts.get("order_count")).longValue();
        long filledOrders = ((Number) counts.get("filled_order_count")).longValue();
        long tradeCount = ((Number) counts.get("trade_count")).longValue();
        long shadowCount = ((Number) counts.get("shadow_count")).longValue();
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("orderCount", orderCount);
        stats.put("filledOrderCount", filledOrders);
        stats.put("tradeCount", tradeCount);
        stats.put("shadowCount", shadowCount);
        stats.put("indicatorCount", indicatorCount);
        stats.put("realizedPnl", Math.round((realized - fees) * 100.0) / 100.0);
        stats.put("fees", Math.round(fees * 100.0) / 100.0);
        stats.put("netPositions", netPositions);
        return stats;
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> withResponseColumns(row, columns)).toList();
    }

    private static Map<String, Object> withResponseColumns(Map<String, Object> row,
                                                           String... columns) {
        Map<String, Object> ordered = new LinkedHashMap<>();
        for (String column : columns) {
            ordered.put(column, row.get(column));
        }
        return ordered;
    }

    private static final class PositionState {
        double longQty;
        double longAvg;
        double shortQty;
        double shortAvg;
    }
}
