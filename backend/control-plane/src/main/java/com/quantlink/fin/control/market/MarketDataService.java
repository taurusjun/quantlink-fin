package com.quantlink.fin.control.market;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * In-memory market data hub. It accepts external ticks (CTP bridge / replay)
 * and, when no external tick has arrived for an instrument, generates a
 * clearly-marked simulated tick so the UI is never silently stale.
 */
@Service
public class MarketDataService {
    public record Tick(
        String instrumentId,
        double lastPrice,
        double bidPrice,
        double askPrice,
        int bidQty,
        int askQty,
        long timestampMs,
        String source,
        double changePct
    ) {
    }

    private final MarketDataBroadcaster broadcaster;
    private final IndicatorEngine indicatorEngine;
    private final SimExchangeService simExchange;
    private final Map<String, Tick> latest = new LinkedHashMap<>();
    private final Map<String, Double> basePrices = new LinkedHashMap<>();
    private final Random random = new Random(42);

    public MarketDataService(MarketDataBroadcaster broadcaster, IndicatorEngine indicatorEngine,
                             SimExchangeService simExchange) {
        this.broadcaster = broadcaster;
        this.indicatorEngine = indicatorEngine;
        this.simExchange = simExchange;
        basePrices.put("au2612", 873.86);
        basePrices.put("ag2612", 11800.0);
        basePrices.put("ag2706", 11850.0);
    }

    public synchronized void accept(Tick tick) {
        latest.put(tick.instrumentId(), tick);
        broadcaster.broadcast(toJson(tick));
        simExchange.onTick(tick);
        indicatorEngine.onTick(tick);
    }

    public synchronized List<Tick> snapshot() {
        return List.copyOf(latest.values());
    }

    public synchronized Tick tick(String instrumentId) {
        return latest.get(instrumentId);
    }

    public synchronized int sessions() {
        return broadcaster.sessions();
    }

    @Scheduled(fixedRate = 1000)
    public synchronized void simulate() {
        final long now = Instant.now().toEpochMilli();
        for (Map.Entry<String, Double> entry : basePrices.entrySet()) {
            String instrument = entry.getKey();
            Tick existing = latest.get(instrument);
            if (existing != null && "external".equals(existing.source())
                && now - existing.timestampMs() < 5_000) {
                continue;
            }
            double base = existing == null ? entry.getValue() : existing.lastPrice();
            double last = base + random.nextGaussian() * base * 0.00005;
            double tick = instrument.startsWith("au") ? 0.02 : 1.0;
            double bid = Math.round((last - tick) / tick) * tick;
            double ask = Math.round((last + tick) / tick) * tick;
            double changePct = (last - entry.getValue()) / entry.getValue() * 100.0;
            Tick tickValue = new Tick(instrument, last, bid, ask,
                5 + random.nextInt(20), 5 + random.nextInt(20),
                now, "simulated", changePct);
            accept(tickValue);
        }
    }

    private static String toJson(Tick tick) {
        return "{\"type\":\"tick\",\"instrumentId\":\"" + tick.instrumentId()
            + "\",\"lastPrice\":" + tick.lastPrice()
            + ",\"bidPrice\":" + tick.bidPrice()
            + ",\"askPrice\":" + tick.askPrice()
            + ",\"bidQty\":" + tick.bidQty()
            + ",\"askQty\":" + tick.askQty()
            + ",\"timestampMs\":" + tick.timestampMs()
            + ",\"source\":\"" + tick.source()
            + "\",\"changePct\":" + tick.changePct() + "}";
    }
}
