package com.quantlink.fin.control.market;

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
    private final Map<String, Signal> signals = new LinkedHashMap<>();
    private long lastBroadcast;
    private long lastShadowMs;

    public StrategySignalService(MarketDataBroadcaster broadcaster, ShadowOrderService shadowOrders,
                                 StrategyExecutionService execution) {
        this.broadcaster = broadcaster;
        this.shadowOrders = shadowOrders;
        this.execution = execution;
        signals.put("TEST-STRAT-OPT-01", new Signal(
            "TEST-STRAT-OPT-01", "RUNNING", "WAITING", 0, 0, 0, System.currentTimeMillis()));
        signals.put("TEST-STRAT-HEDGE-01", new Signal(
            "TEST-STRAT-HEDGE-01", "RUNNING", "FLAT", 0, 0, 0, System.currentTimeMillis()));
    }

    public synchronized void onIndicator(String id, double value, MarketDataService.Tick tick) {
        Signal current = signals.get("TEST-STRAT-OPT-01");
        double spread = current.spreadTicks();
        double emaDelta = current.emaDelta();
        if ("spread_au".equals(id)) {
            spread = value;
        } else if ("fut_ema_au".equals(id)) {
            emaDelta = value;
        }
        String signal = spread >= 2.0 ? "WIDE_SPREAD_QUOTE" : "TWO_SIDED_QUOTE";
        Signal updated = new Signal("TEST-STRAT-OPT-01", "RUNNING", signal,
            tick.lastPrice(), spread, emaDelta, System.currentTimeMillis());
        signals.put("TEST-STRAT-OPT-01", updated);
        Signal hedge = new Signal("TEST-STRAT-HEDGE-01", "RUNNING",
            Math.abs(emaDelta) > 0.5 ? "HEDGE_CHECK" : "FLAT",
            tick.lastPrice(), spread, emaDelta, System.currentTimeMillis());
        signals.put("TEST-STRAT-HEDGE-01", hedge);

        long now = System.currentTimeMillis();
        if ("WIDE_SPREAD_QUOTE".equals(signal) && now - lastShadowMs >= 10_000) {
            lastShadowMs = now;
            shadowOrders.record("TEST-STRAT-OPT-01", "au2612", "B",
                Math.max(0.01, tick.bidPrice()), 1, signal);
            execution.submit("TEST-STRAT-OPT-01", "TEST-001", "au2612", "B",
                Math.max(0.01, tick.bidPrice()), 1, signal);
            broadcaster.broadcast("{\"type\":\"strategy-view\",\"strategyId\":\"TEST-STRAT-OPT-01\",\"reason\":\"shadow\"}");
        }
        if (now - lastBroadcast < 500) {
            return;
        }
        lastBroadcast = now;
        for (Signal signal1 : signals.values()) {
            broadcaster.broadcast(toJson(signal1));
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
