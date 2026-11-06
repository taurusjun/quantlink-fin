package com.quantlink.fin.control.market;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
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
    private final boolean autoSimulate;
    private final Map<String, Tick> latest = new LinkedHashMap<>();
    private final Map<String, Double> basePrices = new LinkedHashMap<>();
    private final Random random = new Random(42);

    public MarketDataService(MarketDataBroadcaster broadcaster, IndicatorEngine indicatorEngine,
                             SimExchangeService simExchange,
                             @Value("${qf.market.auto:true}") boolean autoSimulate) {
        this.broadcaster = broadcaster;
        this.indicatorEngine = indicatorEngine;
        this.simExchange = simExchange;
        this.autoSimulate = autoSimulate;
        basePrices.put("au2612", 873.86);
        basePrices.put("ag2612", 11800.0);
        basePrices.put("ag2706", 11850.0);
    }

    @PostConstruct
    public synchronized void seedFixedTicks() {
        if (autoSimulate) {
            return;
        }
        long now = Instant.now().toEpochMilli();
        accept(new Tick("au2612", 873.86, 873.84, 873.88, 15, 18, now, "fixed", 0));
        accept(new Tick("ag2612", 11800.0, 11799.0, 11801.0, 20, 22, now, "fixed", 0));
        accept(new Tick("ag2706", 11850.0, 11849.0, 11851.0, 12, 14, now, "fixed", 0));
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
        if (!autoSimulate) {
            return;
        }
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
