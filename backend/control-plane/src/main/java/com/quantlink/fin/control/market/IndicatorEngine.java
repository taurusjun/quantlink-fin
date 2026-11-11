package com.quantlink.fin.control.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.IndicatorMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.runtime.option.OptionPricing;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal market-to-indicator pipeline. It consumes live ticks and writes
 * indicator values + broadcasts them to the UI. This is intentionally small:
 * EMA and top-of-book spread are the first two indicators that prove the path.
 */
@Service
public class IndicatorEngine {
    private final IndicatorMapper indicatorMapper;
    private final StrategyCenterMapper strategyMapper;
    private final MarketDataBroadcaster broadcaster;
    private final StrategySignalService signals;
    private final SystemAlertMapper alerts;
    private final Map<String, String> lastAlertStatus = new HashMap<>();
    private final Map<String, Long> lastWrite = new HashMap<>();
    private final Map<String, Double> emaFast = new HashMap<>();
    private final Map<String, Double> emaSlow = new HashMap<>();
    private double basePrice = 873.86;
    private double lastAuPrice = 873.86;
    /**
     * Venue-scoped ticks for pair indicators. Keyed by
     * counterparty+exchange+instrument so a SimNow tick can never be used to
     * compute a SimShengli/SimVenue strategy's spread.
     */
    private final Map<String, MarketDataService.Tick> scopedTicks = new ConcurrentHashMap<>();
    /** Only the qf-indicator-engine worker accesses this map. */
    private final Map<String, CachedScope> strategyScopes = new HashMap<>();
    private final Map<String, String> instrumentExchanges = new HashMap<>();
    private final Map<String, Double> positionQty = new HashMap<>();
    private final Map<String, Long> positionQtyAt = new HashMap<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String, Deque<Double>> pairHistory = new HashMap<>();
    private final Map<String, Long> latencyChecked = new HashMap<>();
    private final Map<String, Double> latencyCache = new HashMap<>();
    private final Map<String, Long> pairSampleAt = new HashMap<>();
    private final BlockingQueue<MarketDataService.Tick> queue = new ArrayBlockingQueue<>(8192);
    private final AtomicLong droppedTicks = new AtomicLong();
    private volatile List<Map<String, Object>> definitions = List.of();
    private volatile List<Double> ivHistory = List.of();
    private long ivHistoryAt;
    private volatile boolean running;
    private Thread worker;
    private long definitionsAt;
    private long lastScopedSweepAt;
    private static final long SCOPED_TICK_TTL_MS = 60_000;
    private static final long SCOPED_SWEEP_INTERVAL_MS = 60_000;
    private static final Set<String> LEGACY_IDS = Set.of(
        "spread_au", "fut_ema_au", "delta_pf", "vega_pf");

    public IndicatorEngine(IndicatorMapper indicatorMapper, StrategyCenterMapper strategyMapper,
                           MarketDataBroadcaster broadcaster, StrategySignalService signals,
                           SystemAlertMapper alerts) {
        this.indicatorMapper = indicatorMapper;
        this.strategyMapper = strategyMapper;
        this.broadcaster = broadcaster;
        this.signals = signals;
        this.alerts = alerts;
    }

    /** Hot-path call: bounded, non-blocking enqueue only. */
    public void onTick(MarketDataService.Tick tick) {
        onTick(tick, null, null);
    }

    /** Hot-path call with the venue context the tick was received on. */
    public void onTick(MarketDataService.Tick tick, String counterpartyId, String exchange) {
        if (tick == null || tick.lastPrice() <= 0) return;
        if (counterpartyId != null && !counterpartyId.isBlank()) {
            scopedTicks.put(scopeKey(counterpartyId, exchange, tick.instrumentId()), tick);
        }
        if (!running) start();
        if (!queue.offer(tick)) {
            droppedTicks.incrementAndGet();
        }
    }

    private static String scopeKey(String counterpartyId, String exchange, String instrumentId) {
        return counterpartyId + "\u0000" + (exchange == null ? "" : exchange)
            + "\u0000" + instrumentId;
    }

    @PostConstruct
    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::run, "qf-indicator-engine");
        worker.setDaemon(true);
        worker.start();
    }

    private void run() {
        while (running || !queue.isEmpty()) {
            try {
                sweepScopedTicks(System.currentTimeMillis());
                MarketDataService.Tick tick = queue.poll(250, TimeUnit.MILLISECONDS);
                if (tick != null) processTick(tick);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException ex) {
                // A bad tick/definition must not stop indicator collection.
            }
        }
    }

    @PreDestroy
    public synchronized void stop() {
        running = false;
        if (worker != null) worker.interrupt();
    }

    public long droppedTicks() {
        return droppedTicks.get();
    }

    private void processTick(MarketDataService.Tick tick) {
        if ("au2612".equals(tick.instrumentId())) {
            double price = tick.lastPrice();
            lastAuPrice = price;
            double fast = ema(emaFast, "au2612", price, 2.0 / 13.0);
            double slow = ema(emaSlow, "au2612", price, 2.0 / 49.0);
            double spreadTicks = tick.bidPrice() > 0 && tick.askPrice() > 0
                ? (tick.askPrice() - tick.bidPrice()) / 0.02 : 0;
            emit("spread_au", spreadTicks, "tick", tick);
            emit("fut_ema_au", fast - slow, "元", tick);

        }
        evaluateDefinitions(tick);
    }

    private void evaluateDefinitions(MarketDataService.Tick tick) {
        long now = System.currentTimeMillis();
        if (now - definitionsAt >= 5_000) {
            try {
                definitions = indicatorMapper.listEnabled();
                definitionsAt = now;
            } catch (RuntimeException ignored) {
                // keep the last known definitions; do not stop market ingestion
            }
        }
        for (Map<String, Object> definition : definitions) {
            String id = text(definition.get("id"));
            if (id.isBlank() || LEGACY_IDS.contains(id)) continue;
            String type = text(definition.get("indicator_type"));
            String symbol = text(definition.get("symbol"));
            String strategyId = text(definition.get("strategy_id"));
            String unit = text(definition.get("unit"));
            Double value = null;
            String status = "OK";
            String message = "";
            if ("OPT_ATM_IV".equals(type) || "OPT_IV_RANK".equals(type)
                || "OPT_25D_RR".equals(type)) {
                // P1-03 phase 2: option IV / IV rank / 25Δ RR are computed by the
                // Agent from its scoped option quotes and arrive on Aeron 2012.
                continue;
            } else if ("DELTA".equals(type)) {
                value = delta(strategyId, symbol);
                if (value == null) status = "STALE";
            } else if ("PAIR_SPREAD".equals(type)) {
                value = pairSpread(symbol, strategyId);
                if (value == null) status = "STALE";
            } else if ("PAIR_ZSCORE".equals(type)) {
                Double spread = pairSpread(symbol, strategyId);
                if (spread == null) {
                    status = "STALE";
                } else {
                    if (now - pairSampleAt.getOrDefault(id, 0L) >= 900) {
                        pairHistory.computeIfAbsent(id, ignored -> new ArrayDeque<>())
                            .addLast(spread);
                        while (pairHistory.get(id).size() > 240) {
                            pairHistory.get(id).removeFirst();
                        }
                        pairSampleAt.put(id, now);
                    }
                    Deque<Double> history = pairHistory.getOrDefault(id, new ArrayDeque<>());
                    if (history.size() < 10) {
                        status = "WARMUP";
                        message = "samples=" + history.size();
                    } else {
                        double mean = history.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                        double variance = history.stream()
                            .mapToDouble(v -> (v - mean) * (v - mean)).average().orElse(0);
                        double std = Math.sqrt(variance);
                        value = std <= 1e-9 ? 0 : (spread - mean) / std;
                    }
                }
            } else if ("PAIR_HEDGE_LATENCY".equals(type)) {
                value = latency(strategyId);
                if (value == null) {
                    status = "NO_DATA";
                    message = "no filled pair order";
                }
            } else if ("SPREAD".equals(type) || "EMA".equals(type)) {
                // P1-03 (option A): EMA and top-of-book spread are computed by
                // the Agent and arrive on Aeron 2012. The management plane must
                // not recompute them from ticks.
                continue;
            } else {
                continue;
            }
            Double warning = threshold(definition.get("warning_threshold"));
            Double critical = threshold(definition.get("critical_threshold"));
            boolean noThreshold = (warning == null || warning == 0)
                && (critical == null || critical == 0);
            if (noThreshold && "OK".equals(status)) {
                // An indicator without warning/critical levels cannot be judged,
                // so it must not render as a healthy "OK".
                status = "UNCONFIGURED";
                message = "warning/critical not configured";
            } else if (value != null && "OK".equals(status)) {
                if (critical != null && value >= critical) {
                    status = "CRIT";
                    message = ">= critical " + critical;
                } else if (warning != null && value >= warning) {
                    status = "WARN";
                    message = ">= warning " + warning;
                }
            }
            updateIndicatorAlert(id, value, status, message);
            emitDefinition(id, value, unit, status, message, tick);
        }
    }

    private void updateIndicatorAlert(String id, Double value, String status, String message) {
        try {
            if ("WARN".equals(status) || "CRIT".equals(status)) {
                String previous = lastAlertStatus.put(id, status);
                if (!status.equals(previous)) {
                    alerts.raise("INDICATOR_" + id, "CRIT".equals(status) ? "P1" : "P2",
                        message, value == null ? 0 : value,
                        "/runbooks/system-alerts#indicators");
                }
            } else if (lastAlertStatus.remove(id) != null) {
                alerts.resolve("INDICATOR_" + id);
            }
        } catch (RuntimeException ignored) {
            // alert persistence must not block the indicator stream
        }
    }

    private static Double threshold(Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    /**
     * Portfolio delta for one instrument: net position x per-unit delta. Futures
     * contribute 1 per lot; options use Black-Scholes with the strategy config
     * and the scoped underlying price.
     */
    Double delta(String strategyId, String instrumentId) {
        if (strategyId == null || strategyId.isBlank()
            || instrumentId == null || instrumentId.isBlank()) {
            return null;
        }
        Double perUnit = instrumentDelta(strategyId, instrumentId);
        if (perUnit == null) return null;
        Double qty = netPosition(strategyId, instrumentId);
        if (qty == null) return null;
        return qty * perUnit;
    }

    private double instrumentDelta(String strategyId, String instrumentId) {
        try {
            Map<String, Object> instrument = strategyMapper.findInstrument(instrumentId);
            if (instrument == null) return 1.0;
            if (!"OPTION".equalsIgnoreCase(text(instrument.get("instrument_type")))) {
                return 1.0;
            }
            Map<String, Object> strategy = strategyMapper.findStrategy(strategyId);
            if (strategy == null) return 1.0;
            Map<String, Object> config = JSON.readValue(
                String.valueOf(strategy.getOrDefault("config_json", "{}")), Map.class);
            double strike = number(config.get("strike"), 0);
            double years = number(config.get("years"), 0.05);
            double rate = number(config.get("rate"), 0.02);
            double iv = number(config.get("iv"), 0.18);
            boolean call = !Boolean.FALSE.equals(config.get("call"));
            String underlying = String.valueOf(config.getOrDefault("underlying",
                config.getOrDefault("underlyingId", "")));
            String counterpartyId = counterparty(strategyId);
            if (strike <= 0 || counterpartyId == null || underlying.isBlank()) return 1.0;
            MarketDataService.Tick tick = scopedTick(counterpartyId, underlying);
            if (tick == null || tick.lastPrice() <= 0) return 1.0;
            return OptionPricing.greeks(tick.lastPrice(), strike, years, rate, iv, call).delta();
        } catch (RuntimeException | java.io.IOException ignored) {
            return 1.0;
        }
    }

    private Double netPosition(String strategyId, String instrumentId) {
        String key = strategyId + "|" + instrumentId;
        long now = System.currentTimeMillis();
        Long at = positionQtyAt.get(key);
        if (at != null && now - at < 2_000) return positionQty.get(key);
        double total = 0;
        try {
            for (Map<String, Object> row : strategyMapper.listPositions(strategyId)) {
                if (!instrumentId.equals(text(row.get("instrument_id")))) continue;
                total += number(row.get("long_qty"), 0) - number(row.get("short_qty"), 0);
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        positionQty.put(key, total);
        positionQtyAt.put(key, now);
        return total;
    }

    Double pairSpread(String symbol, String strategyId) {
        if (symbol == null || strategyId == null || strategyId.isBlank()) return null;
        String[] legs = symbol.split("[/,]");
        if (legs.length < 2) return null;
        String counterpartyId = counterparty(strategyId);
        if (counterpartyId == null) return null;
        MarketDataService.Tick first = scopedTick(counterpartyId, legs[0].trim());
        MarketDataService.Tick second = scopedTick(counterpartyId, legs[1].trim());
        if (first == null || second == null || first.lastPrice() <= 0 || second.lastPrice() <= 0) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (!fresh(first, now) || !fresh(second, now)) return null;
        return first.lastPrice() - second.lastPrice();
    }

    private MarketDataService.Tick scopedTick(String counterpartyId, String instrumentId) {
        String exchange = instrumentExchange(instrumentId);
        MarketDataService.Tick tick = scopedTicks.get(scopeKey(counterpartyId, exchange, instrumentId));
        return tick != null ? tick : scopedTicks.get(scopeKey(counterpartyId, "", instrumentId));
    }

    private String instrumentExchange(String instrumentId) {
        String cached = instrumentExchanges.get(instrumentId);
        if (cached != null) return cached;
        String exchange = "";
        try {
            Map<String, Object> instrument = strategyMapper.findInstrument(instrumentId);
            if (instrument == null) return exchange;
            exchange = text(instrument.get("exchange"));
        } catch (RuntimeException ignored) {
            // Do not cache a transient lookup failure; retry on the next sample.
            return exchange;
        }
        instrumentExchanges.put(instrumentId, exchange);
        return exchange;
    }

    private static boolean fresh(MarketDataService.Tick tick, long now) {
        return !stale(tick, now);
    }

    private static boolean stale(MarketDataService.Tick tick, long now) {
        return tick.timestampMs() > 0 && now - tick.timestampMs() > SCOPED_TICK_TTL_MS;
    }

    /** Worker-only sweep; removes venue ticks no longer usable by pair indicators. */
    private void sweepScopedTicks(long now) {
        if (now - lastScopedSweepAt < SCOPED_SWEEP_INTERVAL_MS) return;
        lastScopedSweepAt = now;
        scopedTicks.entrySet().removeIf(entry -> stale(entry.getValue(), now));
    }

    /** The indicator's owner strategy decides which venue's ticks are valid. */
    private String counterparty(String strategyId) {
        long now = System.currentTimeMillis();
        CachedScope cached = strategyScopes.get(strategyId);
        if (cached != null && now - cached.at() < 30_000) return cached.counterpartyId();
        String counterpartyId = null;
        try {
            Map<String, Object> strategy = strategyMapper.findStrategy(strategyId);
            if (strategy != null) {
                Object value = strategy.get("bound_counterparty_id");
                counterpartyId = value == null ? null : String.valueOf(value);
            }
        } catch (RuntimeException ignored) {
            // Keep the indicator STALE rather than falling back to a global tick.
        }
        strategyScopes.put(strategyId, new CachedScope(counterpartyId, now));
        return counterpartyId;
    }

    private record CachedScope(String counterpartyId, long at) {
    }

    private Double latency(String strategyId) {
        if (strategyId == null || strategyId.isBlank()) return null;
        long now = System.currentTimeMillis();
        if (now - latencyChecked.getOrDefault(strategyId, 0L) >= 2_000) {
            try {
                latencyCache.put(strategyId, indicatorMapper.latestFillLatency(strategyId));
            } catch (RuntimeException ex) {
                latencyCache.remove(strategyId);
            }
            latencyChecked.put(strategyId, now);
        }
        return latencyCache.get(strategyId);
    }

    private void emitDefinition(String id, Double value, String unit,
                                String status, String message, MarketDataService.Tick tick) {
        long now = System.currentTimeMillis();
        if (now - lastWrite.getOrDefault(id, 0L) < 900) return;
        lastWrite.put(id, now);
        try {
            indicatorMapper.insertValue(id, value, status, message);
        } catch (RuntimeException ignored) {
            // definition can be removed while the market loop is running
        }
        broadcaster.broadcast(WsJson.event("indicator", WsJson.fields(
            "id", id, "value", value, "unit", unit, "status", status,
            "timestampMs", now)));
        if (value != null) {
            signals.onIndicator(id, value, tick);
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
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
            indicatorMapper.insertValue(id, value, "OK", "");
        } catch (RuntimeException ignored) {
            // indicator definition may not be seeded yet; UI still gets the WS value
        }
        String json = "{\"type\":\"indicator\",\"id\":\"" + id + "\",\"value\":"
            + value + ",\"unit\":\"" + unit + "\",\"status\":\"OK\",\"timestampMs\":" + now + "}";
        broadcaster.broadcast(json);
        signals.onIndicator(id, value, tick);
    }
}
