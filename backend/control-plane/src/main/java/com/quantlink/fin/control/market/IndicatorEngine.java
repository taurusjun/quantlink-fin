package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.IndicatorMapper;
import com.quantlink.fin.control.portfolio.PortfolioController;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Lazy;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal market-to-indicator pipeline. It consumes live ticks and writes
 * indicator values + broadcasts them to the UI. This is intentionally small:
 * EMA and top-of-book spread are the first two indicators that prove the path.
 */
@Service
public class IndicatorEngine {
    private final IndicatorMapper indicatorMapper;
    private final MarketDataBroadcaster broadcaster;
    private final StrategySignalService signals;
    private final PortfolioController portfolio;
    private long lastPortfolioWrite;
    private final Map<String, Long> lastWrite = new HashMap<>();
    private final Map<String, Double> emaFast = new HashMap<>();
    private final Map<String, Double> emaSlow = new HashMap<>();
    private double basePrice = 873.86;
    private double lastAuPrice = 873.86;
    private final Map<String, Double> optionIv = new HashMap<>();
    private final Map<String, MarketDataService.Tick> lastTicks = new HashMap<>();
    private final Map<String, Deque<Double>> pairHistory = new HashMap<>();
    private final Map<String, Long> latencyChecked = new HashMap<>();
    private final Map<String, Double> latencyCache = new HashMap<>();
    private final Map<String, Long> pairSampleAt = new HashMap<>();
    private final BlockingQueue<MarketDataService.Tick> queue = new ArrayBlockingQueue<>(8192);
    private final AtomicLong droppedTicks = new AtomicLong();
    private volatile List<Map<String, Object>> definitions = List.of();
    private volatile boolean running;
    private Thread worker;
    private long definitionsAt;
    private double lastIv = 18.0;
    private double lastIvRank = 50.0;
    private double lastRr25 = 1.8;
    private static final Set<String> LEGACY_IDS = Set.of(
        "spread_au", "fut_ema_au", "iv_atm_au", "iv_rank_au", "rr25_au",
        "delta_pf", "vega_pf");
    private static final Pattern OPTION = Pattern.compile("^au(\\d{4})([CP])([0-9.]+)$");

    public IndicatorEngine(IndicatorMapper indicatorMapper, MarketDataBroadcaster broadcaster,
                           StrategySignalService signals, @Lazy PortfolioController portfolio) {
        this.indicatorMapper = indicatorMapper;
        this.broadcaster = broadcaster;
        this.signals = signals;
        this.portfolio = portfolio;
    }

    /** Hot-path call: bounded, non-blocking enqueue only. */
    public void onTick(MarketDataService.Tick tick) {
        if (tick == null || tick.lastPrice() <= 0) return;
        if (!running) start();
        if (!queue.offer(tick)) {
            droppedTicks.incrementAndGet();
        }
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
        lastTicks.put(tick.instrumentId(), tick);
        if (tick.instrumentId().startsWith("au") && tick.instrumentId().length() > 8) {
            onOptionTick(tick);
        } else if ("au2612".equals(tick.instrumentId())) {
            double price = tick.lastPrice();
            lastAuPrice = price;
            double fast = ema(emaFast, "au2612", price, 2.0 / 13.0);
            double slow = ema(emaSlow, "au2612", price, 2.0 / 49.0);
            double spreadTicks = tick.bidPrice() > 0 && tick.askPrice() > 0
                ? (tick.askPrice() - tick.bidPrice()) / 0.02 : 0;
            emit("spread_au", spreadTicks, "tick", tick);
            emit("fut_ema_au", fast - slow, "元", tick);

            // Model-derived option indicators until real option ticks are subscribed.
            double iv = 18.0 + (price - basePrice) * 0.2 + (spreadTicks - 2.0) * 0.1;
            iv = Math.max(5, Math.min(80, iv));
            lastIv = iv;
            lastIvRank = Math.max(0, Math.min(100, 50 + (iv - 18) * 5));
            lastRr25 = 1.8 + (iv - 18) * 0.4;
            emit("iv_atm_au", lastIv, "%", tick);
            emit("iv_rank_au", lastIvRank, "0-100", tick);
            emit("rr25_au", lastRr25, "vol pt", tick);

            long now = System.currentTimeMillis();
            if (now - lastPortfolioWrite >= 1000) {
                lastPortfolioWrite = now;
                try {
                    PortfolioController.PortfolioView view = portfolio.live();
                    emit("delta_pf", view.delta(), "元", tick);
                    emit("vega_pf", view.vega(), "元/vol", tick);
                } catch (RuntimeException ignored) {
                    // keep market indicators alive even if portfolio snapshot is unavailable
                }
            }
        }
        evaluateDefinitions(tick);
    }

    private void onOptionTick(MarketDataService.Tick tick) {
        Matcher matcher = OPTION.matcher(tick.instrumentId());
        if (!matcher.matches() || lastAuPrice <= 0 || tick.lastPrice() <= 0) {
            return;
        }
        int expiry = Integer.parseInt(matcher.group(1));
        boolean call = "C".equals(matcher.group(2));
        double strike = Double.parseDouble(matcher.group(3));
        double years = yearsToExpiry(expiry);
        double iv = OptionPricing.impliedVol(tick.lastPrice(), lastAuPrice, strike, years, 0.02, call);
        if (!Double.isFinite(iv) || iv <= 0.01 || iv >= 5) {
            return;
        }
        optionIv.put(tick.instrumentId(), iv);
        if (Math.abs(strike - lastAuPrice) < 20) {
            lastIv = iv * 100;
            lastIvRank = Math.max(0, Math.min(100, (lastIv - 10) / 40 * 100));
            lastRr25 = (iv - 0.18) * 100;
            emit("iv_atm_au", lastIv, "%", tick);
            emit("iv_rank_au", lastIvRank, "0-100", tick);
            emit("rr25_au", lastRr25, "vol pt", tick);
        }
    }

    /**
     * Evaluate every configured strategy/global indicator from the same tick.
     * The old implementation wrote only hard-coded IDs, so definitions created
     * by the strategy wizard never received a value.
     */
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
            if ("OPT_ATM_IV".equals(type)) {
                value = lastIv;
            } else if ("OPT_IV_RANK".equals(type)) {
                value = lastIvRank;
            } else if ("OPT_25D_RR".equals(type)) {
                value = lastRr25;
            } else if ("PAIR_SPREAD".equals(type)) {
                value = pairSpread(symbol);
                if (value == null) status = "STALE";
            } else if ("PAIR_ZSCORE".equals(type)) {
                Double spread = pairSpread(symbol);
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
            } else if ("SPREAD".equals(type)) {
                value = pairSpread(symbol);
                if (value == null) status = "STALE";
            } else if ("EMA".equals(type)) {
                value = emaFast.getOrDefault(symbol, 0.0) - emaSlow.getOrDefault(symbol, 0.0);
                if (emaFast.get(symbol) == null) status = "STALE";
            } else {
                continue;
            }
            emitDefinition(id, value, unit, status, message, tick);
        }
    }

    private Double pairSpread(String symbol) {
        if (symbol == null) return null;
        String[] legs = symbol.split("[/,]");
        if (legs.length < 2) return null;
        MarketDataService.Tick first = lastTicks.get(legs[0].trim());
        MarketDataService.Tick second = lastTicks.get(legs[1].trim());
        if (first == null || second == null || first.lastPrice() <= 0 || second.lastPrice() <= 0) {
            return null;
        }
        return first.lastPrice() - second.lastPrice();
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
        String jsonValue = value == null ? "null" : value.toString();
        broadcaster.broadcast("{\"type\":\"indicator\",\"id\":\"" + id + "\",\"value\":"
            + jsonValue + ",\"unit\":\"" + unit + "\",\"status\":\"" + status
            + "\",\"timestampMs\":" + now + "}");
        if (value != null) {
            signals.onIndicator(id, value, tick);
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static double yearsToExpiry(int expiry) {
        YearMonth yearMonth = YearMonth.of(expiry / 100, expiry % 100);
        long days = Math.max(1, ChronoUnit.DAYS.between(LocalDate.now(), yearMonth.atEndOfMonth()));
        return days / 365.0;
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
