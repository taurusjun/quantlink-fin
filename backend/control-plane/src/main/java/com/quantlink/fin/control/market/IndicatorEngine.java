package com.quantlink.fin.control.market;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Minimal market-to-indicator pipeline. It consumes live ticks and writes
 * indicator values + broadcasts them to the UI. This is intentionally small:
 * EMA and top-of-book spread are the first two indicators that prove the path.
 */
@Service
public class IndicatorEngine {
    private final JdbcTemplate jdbc;
    private final MarketDataBroadcaster broadcaster;
    private final StrategySignalService signals;
    private final Map<String, Long> lastWrite = new HashMap<>();
    private final Map<String, Double> emaFast = new HashMap<>();
    private final Map<String, Double> emaSlow = new HashMap<>();
    private double basePrice = 873.86;

    public IndicatorEngine(JdbcTemplate jdbc, MarketDataBroadcaster broadcaster,
                           StrategySignalService signals) {
        this.jdbc = jdbc;
        this.broadcaster = broadcaster;
        this.signals = signals;
    }

    public void onTick(MarketDataService.Tick tick) {
        if (!"au2612".equals(tick.instrumentId())) {
            return;
        }
        double price = tick.lastPrice();
        double fast = ema(emaFast, "au2612", price, 2.0 / 13.0);
        double slow = ema(emaSlow, "au2612", price, 2.0 / 49.0);
        double spreadTicks = tick.bidPrice() > 0 && tick.askPrice() > 0
            ? (tick.askPrice() - tick.bidPrice()) / 0.02 : 0;
        emit("spread_au", spreadTicks, "tick", tick);
        emit("fut_ema_au", fast - slow, "元", tick);

        // Model-derived option indicators until real option ticks are subscribed.
        double iv = 18.0 + (price - basePrice) * 0.2 + (spreadTicks - 2.0) * 0.1;
        iv = Math.max(5, Math.min(80, iv));
        emit("iv_atm_au", iv, "%", tick);
        emit("iv_rank_au", Math.max(0, Math.min(100, 50 + (iv - 18) * 5)), "0-100", tick);
        emit("rr25_au", 1.8 + (iv - 18) * 0.4, "vol pt", tick);
    }

    private double ema(Map<String, Double> values, String instrument, double price, double alpha) {
        double previous = values.getOrDefault(instrument, price);
        double next = previous + alpha * (price - previous);
        values.put(instrument, next);
        return next;
    }

    private void emit(String id, double value, String unit, MarketDataService.Tick tick) {
        long now = System.currentTimeMillis();
        if (now - lastWrite.getOrDefault(id, 0L) < 900) {
            return;
        }
        lastWrite.put(id, now);
        try {
            jdbc.update("""
                INSERT INTO indicator_values (indicator_id, value, status, message)
                VALUES (?, ?, 'OK', '')
                """, id, value);
        } catch (RuntimeException ignored) {
            // indicator definition may not be seeded yet; UI still gets the WS value
        }
        String json = "{\"type\":\"indicator\",\"id\":\"" + id + "\",\"value\":"
            + value + ",\"unit\":\"" + unit + "\",\"status\":\"OK\",\"timestampMs\":" + now + "}";
        broadcaster.broadcast(json);
        signals.onIndicator(id, value, tick);
    }
}
