package com.quantlink.fin.control.market;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class StrategySignalService {
    public record Signal(
        String strategyId,
        String status,
        String signal,
        double price,
        double spreadTicks,
        double emaDelta,
        long updatedAt
    ) {
    }

    private final MarketDataBroadcaster broadcaster;
    private final ShadowOrderService shadowOrders;
    private final StrategyExecutionService execution;
    private final JdbcTemplate jdbc;
    private final Map<String, Signal> signals = new LinkedHashMap<>();
    private final Map<String, Long> lastShadowMs = new LinkedHashMap<>();
    private long lastBroadcast;

    public StrategySignalService(MarketDataBroadcaster broadcaster, ShadowOrderService shadowOrders,
                                 StrategyExecutionService execution, JdbcTemplate jdbc) {
        this.broadcaster = broadcaster;
        this.shadowOrders = shadowOrders;
        this.execution = execution;
        this.jdbc = jdbc;
    }

    /**
     * Consume an indicator update and drive every active strategy whose
     * configured underlying matches the tick. No strategy id is hard-coded.
     */
    public synchronized void onIndicator(String id, double value, MarketDataService.Tick tick) {
        List<Map<String, Object>> strategies = jdbc.queryForList("""
            SELECT id, strategy_type, config_json->>'underlying' AS target
            FROM strategies
            WHERE status = 'ACTIVE'
            ORDER BY id
            """);

        double spread = 0;
        double emaDelta = 0;
        Signal current = signals.values().stream().findFirst().orElse(null);
        if (current != null) {
            spread = current.spreadTicks();
            emaDelta = current.emaDelta();
        }
        if ("spread_au".equals(id)) {
            spread = value;
        } else if ("fut_ema_au".equals(id)) {
            emaDelta = value;
        }

        long now = System.currentTimeMillis();
        for (Map<String, Object> strategy : strategies) {
            String strategyId = String.valueOf(strategy.get("id"));
            String type = String.valueOf(strategy.get("strategy_type"));
            String target = strategy.get("target") == null ? "" : String.valueOf(strategy.get("target"));
            if (!target.isBlank() && !target.equals(tick.instrumentId())) {
                continue;
            }

            String signal;
            if ("simple_hedging".equals(type)) {
                signal = Math.abs(emaDelta) > 0.5 ? "HEDGE_CHECK" : "FLAT";
            } else if ("option_quoting".equals(type)) {
                signal = spread >= 2.0 ? "WIDE_SPREAD_QUOTE" : "TWO_SIDED_QUOTE";
            } else {
                signal = "MONITOR";
            }

            Signal updated = new Signal(strategyId, "RUNNING", signal,
                tick.lastPrice(), spread, emaDelta, now);
            signals.put(strategyId, updated);

            if ("option_quoting".equals(type) && "WIDE_SPREAD_QUOTE".equals(signal)) {
                long last = lastShadowMs.getOrDefault(strategyId, 0L);
                if (now - last >= 10_000) {
                    lastShadowMs.put(strategyId, now);
                    String instrument = target.isBlank() ? tick.instrumentId() : target;
                    shadowOrders.record(strategyId, instrument, "B",
                        Math.max(0.01, tick.bidPrice()), 1, signal);
                    execution.submit(strategyId, "SIMLOCAL-001", instrument, "B",
                        Math.max(0.01, tick.bidPrice()), 1, signal);
                    broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\""
                        + strategyId + "\",\"reason\":\"shadow\"}");
                }
            }
        }

        if (now - lastBroadcast < 500) {
            return;
        }
        lastBroadcast = now;
        for (Signal signal : signals.values()) {
            broadcaster.broadcast(toJson(signal));
        }
    }

    public synchronized List<Signal> snapshot() {
        return List.copyOf(signals.values());
    }

    private static String toJson(Signal signal) {
        return "{\"type\":\"strategy\",\"strategyId\":\"" + signal.strategyId()
            + "\",\"status\":\"" + signal.status()
            + "\",\"signal\":\"" + signal.signal()
            + "\",\"price\":" + signal.price()
            + ",\"spreadTicks\":" + signal.spreadTicks()
            + ",\"emaDelta\":" + signal.emaDelta()
            + ",\"updatedAt\":" + signal.updatedAt() + "}";
    }
}
