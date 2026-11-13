package com.quantlink.fin.control.market;

import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.telemetry.TelemetryEvent;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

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
        double changePct,
        double[] bidPrices,
        int[] bidQtys,
        double[] askPrices,
        int[] askQtys,
        long volume,
        double openInterest
    ) {
        public Tick(String instrumentId, double lastPrice, double bidPrice, double askPrice,
                    int bidQty, int askQty, long timestampMs, String source, double changePct) {
            this(instrumentId, lastPrice, bidPrice, askPrice, bidQty, askQty, timestampMs,
                source, changePct, new double[]{bidPrice}, new int[]{bidQty},
                new double[]{askPrice}, new int[]{askQty}, 0L, 0.0);
        }

        public Tick(String instrumentId, double lastPrice, double bidPrice, double askPrice,
                    int bidQty, int askQty, long timestampMs, String source, double changePct,
                    double[] bidPrices, int[] bidQtys, double[] askPrices, int[] askQtys) {
            this(instrumentId, lastPrice, bidPrice, askPrice, bidQty, askQty, timestampMs,
                source, changePct, bidPrices, bidQtys, askPrices, askQtys, 0L, 0.0);
        }

        public Tick {
            if (bidPrices == null || bidPrices.length == 0) bidPrices = new double[]{bidPrice};
            if (bidQtys == null || bidQtys.length == 0) bidQtys = new int[]{bidQty};
            if (askPrices == null || askPrices.length == 0) askPrices = new double[]{askPrice};
            if (askQtys == null || askQtys.length == 0) askQtys = new int[]{askQty};
            bidPrices = bidPrices.clone();
            bidQtys = bidQtys.clone();
            askPrices = askPrices.clone();
            askQtys = askQtys.clone();
        }

        public double bidPrice(int level) {
            return level >= 0 && level < bidPrices.length ? bidPrices[level] : 0;
        }

        public double askPrice(int level) {
            return level >= 0 && level < askPrices.length ? askPrices[level] : 0;
        }
    }

    private final MarketDataBroadcaster broadcaster;
    private final TelemetryService telemetry;
    private final int tickSample;
    private final AtomicLong tickCounter = new AtomicLong();
    private final boolean autoSimulate;
    private final Map<String, Tick> latest = new LinkedHashMap<>();
    /**
     * P1-08: which source last fed each instrument. "*" means the same
     * instrument is quoted by more than one venue, so the global (unscoped)
     * lookup is ambiguous and must return null instead of a random venue.
     */
    private final Map<String, String> instrumentSource = new LinkedHashMap<>();
    private final Map<String, Tick> scoped = new LinkedHashMap<>();
    private final Map<String, Tick> scopedVenue = new LinkedHashMap<>();
    private final Map<String, Double> basePrices = new LinkedHashMap<>();
    private final Random random = new Random(42);

    public MarketDataService(MarketDataBroadcaster broadcaster,
                             TelemetryService telemetry,
                             @Value("${qf.market.auto:false}") boolean autoSimulate,
                             @Value("${qf.environment:SHADOW}") String environment,
                             @Value("${qf.telemetry.tick-sample:10}") int tickSample) {
        this.broadcaster = broadcaster;
        this.telemetry = telemetry;
        this.tickSample = Math.max(1, tickSample);
        if (autoSimulate && "LIVE".equalsIgnoreCase(environment)) {
            throw new IllegalStateException(
                "qf.market.auto must stay false when qf.environment=LIVE");
        }
        this.autoSimulate = autoSimulate;
        basePrices.put("au2612", 873.86);
        basePrices.put("ag2612", 11800.0);
        basePrices.put("ag2706", 11850.0);
    }

    private synchronized void accept(Tick tick) {
        Tick existing = latest.get(tick.instrumentId());
        if (isSyntheticSource(tick.source()) && existing != null
            && isRealSource(existing.source())) {
            // A simulated/replay tick must never overwrite a live venue source.
            return;
        }
        if (existing != null && tick.timestampMs() > 0
            && existing.timestampMs() > tick.timestampMs()) {
            // Out-of-order/replayed tick. Keep the newer observation.
            return;
        }
        latest.put(tick.instrumentId(), tick);
        String source = tick.source() == null ? "" : tick.source();
        String previousSource = instrumentSource.get(tick.instrumentId());
        if (previousSource == null) {
            instrumentSource.put(tick.instrumentId(), source);
        } else if (!previousSource.equals(source)) {
            instrumentSource.put(tick.instrumentId(), "*");
        }
        // No unscoped tick is broadcast to the management UI. Consumers must
        // query a concrete counterparty/exchange scope.
        // SimLocal is retired. SimVenue owns its matching in its own service;
        // the management plane must not feed venue ticks into an in-process
        // SimExchange (that would create a hidden second matching venue).
        if (tickCounter.incrementAndGet() % tickSample == 0) {
            boolean synthetic = tick.source() != null
                && (tick.source().contains("sim") || tick.source().contains("synthetic"));
            telemetry.write(new TelemetryEvent.MarketDataTick(
                Instant.ofEpochMilli(tick.timestampMs() <= 0 ? System.currentTimeMillis()
                    : tick.timestampMs()),
                tick.instrumentId(), tick.lastPrice(), 0, 0, synthetic,
                tick.bidPrice(), tick.bidQty(), tick.askPrice(), tick.askQty(),
                tick.source() == null ? "" : tick.source()));
        }
    }

    /** Number of instrument/venue scopes, never a global instrument count. */
    public synchronized int scopedInstrumentCount() {
        return scoped.size() + scopedVenue.size();
    }

    /** All scoped ticks, used by runtime fallbacks; never a global-instrument quote. */
    public synchronized List<Tick> allTicks() {
        Map<String, Tick> out = new LinkedHashMap<>();
        out.putAll(scoped);
        out.putAll(scopedVenue);
        return new java.util.ArrayList<>(out.values());
    }

    /** Scoped tick for a concrete counterparty/exchange/instrument triple. */
    public synchronized Tick tick(String counterpartyId, String exchange, String instrumentId) {
        if (counterpartyId == null || counterpartyId.isBlank()
            || exchange == null || exchange.isBlank()) {
            return null;
        }
        Tick exact = scoped.get(scopedKey(counterpartyId, exchange, instrumentId));
        return exact != null ? exact : scopedVenue.get(venueKey(counterpartyId, instrumentId));
    }

    /**
     * Venue-scoped tick when the Aeron stream does not carry an exchange
     * dimension. This is still isolated by counterparty; it never falls back
     * to a global instrument quote from another venue.
     */
    public synchronized void accept(Tick tick, String counterpartyId) {
        Tick clean = sanitize(tick);
        if (counterpartyId == null || counterpartyId.isBlank() || clean == null) {
            // An unattributed or unusable tick must never become a global quote.
            return;
        }
        String venueKey = venueKey(counterpartyId, clean.instrumentId());
        if (olderThan(clean, scopedVenue.get(venueKey))) return;
        scopedVenue.put(venueKey, clean);
        accept(clean);
        broadcaster.broadcast(toJson(clean, counterpartyId, ""));
    }

    public synchronized void accept(Tick tick, String counterpartyId, String exchange) {
        Tick clean = sanitize(tick);
        if (counterpartyId == null || counterpartyId.isBlank() || clean == null) {
            return;
        }
        String venueKey = venueKey(counterpartyId, clean.instrumentId());
        if (olderThan(clean, scopedVenue.get(venueKey))) return;
        scopedVenue.put(venueKey, clean);
        if (exchange != null && !exchange.isBlank()) {
            String scopedKey = scopedKey(counterpartyId, exchange, clean.instrumentId());
            if (!olderThan(clean, scoped.get(scopedKey))) {
                scoped.put(scopedKey, clean);
            }
        }
        accept(clean);
        broadcaster.broadcast(toJson(clean, counterpartyId,
            exchange == null ? "" : exchange));
    }

    /**
     * CTP publishes {@link Double#MAX_VALUE} for an empty price level. A single
     * sentinel makes mid/spread arithmetic ~1.79e308, so invalid prices are
     * replaced with 0 ("no quote") at the boundary. A tick with no usable side
     * at all is discarded instead of poisoning the venue cache.
     */
    private static Tick sanitize(Tick tick) {
        if (tick == null || tick.instrumentId() == null || tick.instrumentId().isBlank()) {
            return null;
        }
        double last = price(tick.lastPrice());
        double bid = price(tick.bidPrice());
        double ask = price(tick.askPrice());
        if (last == 0 && bid == 0 && ask == 0) {
            return null;
        }
        return new Tick(tick.instrumentId(), last, bid, ask,
            Math.max(0, tick.bidQty()), Math.max(0, tick.askQty()),
            tick.timestampMs(), tick.source(), change(tick.changePct()),
            prices(tick.bidPrices()), tick.bidQtys(), prices(tick.askPrices()),
            tick.askQtys(), Math.max(0, tick.volume()), tick.openInterest());
    }

    private static double price(double value) {
        // 1e12 is far above any real futures/option price and far below DBL_MAX.
        return Double.isFinite(value) && value > 0 && value < 1.0e12 ? value : 0;
    }

    private static double change(double value) {
        // DBL_MAX is finite, so a plain isFinite check would still let CTP's
        // sentinel through. A daily change beyond 1000% is never real.
        return Double.isFinite(value) && Math.abs(value) < 1000 ? value : 0;
    }

    private static double[] prices(double[] values) {
        if (values == null || values.length == 0) return new double[]{0};
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) out[i] = price(values[i]);
        return out;
    }

    /**
     * SimVenue mixes a replay publisher (historical timestamps) with a synthetic
     * publisher (wall clock). A late replay tick must not replace a newer one,
     * otherwise the venue cache and every freshness check regress by minutes.
     */
    private static boolean olderThan(Tick candidate, Tick current) {
        return current != null && candidate.timestampMs() > 0
            && current.timestampMs() > candidate.timestampMs();
    }

    private static String scopedKey(String counterpartyId, String exchange, String instrumentId) {
        return counterpartyId + "\u0000" + exchange + "\u0000" + instrumentId;
    }

    private static String venueKey(String counterpartyId, String instrumentId) {
        return counterpartyId + "\u0000" + instrumentId;
    }

    public synchronized long latestAgeMs() {
        long newest = 0;
        for (Tick tick : latest.values()) newest = Math.max(newest, tick.timestampMs());
        return newest <= 0 ? -1 : Math.max(0, System.currentTimeMillis() - newest);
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
            if (existing != null && isRealSource(existing.source())
                && now - existing.timestampMs() < 5_000) {
                continue;
            }
            double base = existing == null ? entry.getValue() : existing.lastPrice();
            double last = base + random.nextGaussian() * base * 0.00005;
            double tick = instrument.startsWith("au") ? 0.02 : 1.0;
            double bid = Math.round((last - tick) / tick) * tick;
            double ask = Math.round((last + tick) / tick) * tick;
            double changePct = (last - entry.getValue()) / entry.getValue() * 100.0;
            double[] bidPrices = new double[5];
            int[] bidQtys = new int[5];
            double[] askPrices = new double[5];
            int[] askQtys = new int[5];
            for (int level = 0; level < 5; level++) {
                bidPrices[level] = Math.round((bid - tick * level) / tick) * tick;
                askPrices[level] = Math.round((ask + tick * level) / tick) * tick;
                bidQtys[level] = 5 + random.nextInt(20);
                askQtys[level] = 5 + random.nextInt(20);
            }
            Tick tickValue = new Tick(instrument, last, bid, ask,
                bidQtys[0], askQtys[0], now, "simulated", changePct,
                bidPrices, bidQtys, askPrices, askQtys);
            accept(tickValue);
        }
    }

    private static boolean isSyntheticSource(String source) {
        if (source == null) return true;
        String value = source.toLowerCase(java.util.Locale.ROOT);
        return value.contains("sim") || value.contains("synthetic") || value.contains("replay");
    }

    private static boolean isRealSource(String source) {
        if (source == null) return false;
        String value = source.toLowerCase(java.util.Locale.ROOT);
        return value.contains("aeron") || value.contains("ctp")
            || value.contains("external");
    }

    private static String toJson(Tick tick, String counterpartyId, String exchange) {
        return "{\"type\":\"tick\",\"counterpartyId\":\"" + counterpartyId
            + "\",\"exchange\":\"" + exchange
            + "\",\"instrumentId\":\"" + tick.instrumentId()
            + "\",\"lastPrice\":" + tick.lastPrice()
            + ",\"bidPrice\":" + tick.bidPrice()
            + ",\"askPrice\":" + tick.askPrice()
            + ",\"bidQty\":" + tick.bidQty()
            + ",\"askQty\":" + tick.askQty()
            + ",\"bidPrices\":" + array(tick.bidPrices())
            + ",\"bidQtys\":" + array(tick.bidQtys())
            + ",\"askPrices\":" + array(tick.askPrices())
            + ",\"askQtys\":" + array(tick.askQtys())
            + ",\"timestampMs\":" + tick.timestampMs()
            + ",\"source\":\"" + tick.source()
            + "\",\"changePct\":" + tick.changePct() + "}";
    }

    private static String array(double[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(',');
            out.append(values[i]);
        }
        return out.append(']').toString();
    }

    private static String array(int[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.append(',');
            out.append(values[i]);
        }
        return out.append(']').toString();
    }
}
