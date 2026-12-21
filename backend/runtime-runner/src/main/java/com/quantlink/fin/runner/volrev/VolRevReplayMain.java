package com.quantlink.fin.runner.volrev;

import com.fasterxml.jackson.databind.JsonNode;
import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.runner.centre.CentreAdjustment;
import com.quantlink.fin.runner.centre.CentreFrame;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quantlink.fin.runner.panel.CenterStore;
import com.quantlink.fin.runner.panel.OptionPanelEngine;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;
import com.quantlink.fin.runner.panel.ReplayExport;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Offline backtest of the vol_reversion strategy: replays an export of
 * {@code tools/market-data/export_panel_replay.py} through the same
 * {@link VolRevEngine} the live runner uses, with {@link CrossMatcher} in place
 * of the ORS. The centre comes from the centre service's own code
 * ({@link OptionPanelEngine} in {@link OptionPanelEngine.CentreMode#COMPUTE}),
 * run in-process minute by minute, so the backtest trades the centre live
 * trading would get.</p>
 *
 * <pre>
 * VolRevReplayMain --csv build/replay/pl2612_volrev.csv --multiplier 20 --out build/replay/volrev-pl2612
 *     [--config volrev.json] [--option-fee 1] [--futures-fee 3] [--trade-from 20261016] [--center-dir dir]
 *     [--centre-csv research_centre.csv]   (parity mode: the research's own centre frames)
 *     [--leg-controls controls.json]       (per-contract controls taking effect at given times)
 *     [--centre-adjust adjust.json]        (manual centre adjustments taking effect at given times)
 * </pre>
 *
 * <p>{@code --leg-controls} is a JSON array of revisions as the control plane serves them, each
 * with the local time it takes effect: {@code [{"at":"2026-10-20T10:00:00","revision":1,
 * "controls":[{"instrumentId":"PL612P8800","mode":"HALT"}]}]}. A revision lists every
 * controlled contract; the ones it leaves out go back to the default.</p>
 *
 * <p>{@code --centre-adjust} is a JSON array of adjustment versions as the control plane serves
 * them, each with the local time the centre service picks it up: {@code [{"at":"2026-10-20T10:00:00",
 * "revision":1,"offsets":{"9600":0.005},"expiryKind":"PERIOD","expiryDay":null}]}. The chain is the
 * replayed one; an empty {@code offsets} resets it.</p>
 *
 * <p>The futures quote is the export's forward plus and minus half a futures
 * tick: the research hedges at the forward with half a tick of slippage.</p>
 */
public final class VolRevReplayMain {
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /** What one replay produced. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

    record Result(String underlying, List<CrossMatcher.Fill> fills, List<Map<String, Object>> days, List<String> alerts,
                  VolRevEngine.Totals totals, int centreViews, String firstWarm) {
    }

    private VolRevReplayMain() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> options = options(args);
        Path csv = Path.of(required(options, "csv"));
        Path out = Path.of(required(options, "out"));
        double multiplier = Double.parseDouble(required(options, "multiplier"));
        double optionFee = Double.parseDouble(options.getOrDefault("option-fee", "0"));
        double futuresFee = Double.parseDouble(options.getOrDefault("futures-fee", "0"));
        int tradeFrom = Integer.parseInt(options.getOrDefault("trade-from", "0"));
        String configText = options.containsKey("config") ? Files.readString(Path.of(options.get("config"))) : null;
        CenterStore store = options.containsKey("center-dir")
            ? CenterStore.files(Path.of(options.get("center-dir"))) : CenterStore.none();
        ResearchCentre research = options.containsKey("centre-csv")
            ? ResearchCentre.read(Path.of(options.get("centre-csv"))) : null;
        List<TimedControls> controls = options.containsKey("leg-controls")
            ? readControls(Path.of(options.get("leg-controls"))) : List.of();
        Path adjustFile = options.containsKey("centre-adjust") ? Path.of(options.get("centre-adjust")) : null;
        Result result = run(csv, multiplier, optionFee, futuresFee, tradeFrom, configText, store, research, controls,
            adjustFile);
        write(out, result);
        VolRevEngine.Totals totals = result.totals();
        System.out.printf(Locale.ROOT, "centre views=%d warm from %s%n", result.centreViews(), result.firstWarm());
        System.out.printf(Locale.ROOT, "fills=%d days=%d realized=%.2f unrealized=%.2f fees=%.2f pnl=%.2f -> %s%n",
            result.fills().size(), result.days().size(), totals.realized(), totals.unrealized(), totals.fees(),
            totals.pnl(), out);
    }

    /**
     * @param tradeFrom first trading day new positions may open (yyyymmdd), 0 for any: the research
     *                  only trades after its segment's warm-up days
     */
    /** A control revision and the epoch millisecond it takes effect. */
    record TimedAdjustment(long atMs, CentreAdjustment adjustment) {
    }

    static List<TimedAdjustment> readAdjustments(Path file, String chainId) throws IOException {
        List<TimedAdjustment> out = new ArrayList<>();
        for (JsonNode entry : JSON.readTree(file.toFile())) {
            long at = LocalDateTime.parse(entry.path("at").asText()).atZone(VolRevEngine.ZONE).toInstant().toEpochMilli();
            ObjectNode version = ((ObjectNode) entry.deepCopy()).put("chainId", chainId);
            out.add(new TimedAdjustment(at, CentreAdjustment.parse(version)));
        }
        out.sort(Comparator.comparingLong(TimedAdjustment::atMs));
        return out;
    }

    record TimedControls(long atMs, LegControl.Controls controls) {
    }

    static List<TimedControls> readControls(Path file) throws IOException {
        List<TimedControls> out = new ArrayList<>();
        for (JsonNode entry : JSON.readTree(file.toFile())) {
            long at = LocalDateTime.parse(entry.path("at").asText()).atZone(VolRevEngine.ZONE).toInstant().toEpochMilli();
            out.add(new TimedControls(at, LegControl.Controls.parse(entry)));
        }
        out.sort(Comparator.comparingLong(TimedControls::atMs));
        return out;
    }

    static Result run(Path csv, double multiplier, double optionFee, double futuresFee, int tradeFrom,
                      String configText, CenterStore store, ResearchCentre research,
                      List<TimedControls> controls, Path adjustFile) throws IOException {
        ReplayExport export = ReplayExport.read(csv);
        JsonNode meta = JSON.readTree(csv.resolveSibling(csv.getFileName() + ".meta.json").toFile());
        // the futures code as the options name it (PL612 for PL612C8700), not the research's chain id
        String underlying = underlyingOf(export);
        String product = meta.path("product").asText();
        double futTick = meta.path("futTick").asDouble(Double.NaN);
        if (!(futTick > 0)) throw new IllegalArgumentException("export meta has no futTick; re-export it");
        Map<Integer, Double> preSettle = new HashMap<>();
        meta.path("preSettle").fields().forEachRemaining(entry ->
            preSettle.put(Integer.parseInt(entry.getKey()), entry.getValue().asDouble()));

        VolRevConfig config = configText != null ? VolRevConfig.parse(configText)
            : VolRevConfig.parse("{\"volReversion\":{\"chains\":[{\"underlying\":\"" + underlying + "\"}]}}");
        List<LocalDate> days = new ArrayList<>(export.calendar());
        days.sort(null);
        TradingDayClock clock = new TradingDayClock(days);
        VolRevEngine.ChainSpec spec = new VolRevEngine.ChainSpec(underlying, product, export.expiry(),
            export.optionTick(), multiplier, multiplier, export.phases());
        CrossMatcher matcher = new CrossMatcher(underlying, optionFee, futuresFee);
        List<String> alerts = new ArrayList<>();
        VolRevEngine engine = new VolRevEngine("replay", config, List.of(spec), clock, matcher,
            (code, instrument, message) -> alerts.add(code + " " + instrument + " " + message));
        // the centre service's code, run on the replay clock; no display fits are needed
        // keyed by the futures code, as the centre service names its chains and the strategy reads them
        OptionPanelEngine.ChainSpec centreSpec = new OptionPanelEngine.ChainSpec(underlying, export.spec().terms(),
            export.expiry(), export.phases(), 5_000, export.optionTick());
        OptionPanelEngine centre = new OptionPanelEngine(List.of(centreSpec), 0.0, export.calendar(),
            export.rows().isEmpty() ? 0 : export.rows().get(0).ts(), Long.MAX_VALUE / 4, store,
            OptionPanelEngine.CentreMode.COMPUTE);
        centre.onFeed(QuoteCenterFeed.State.UP, "", 1, export.rows().isEmpty() ? 0 : export.rows().get(0).ts());
        long lastViewAt = Long.MIN_VALUE;
        long seq = 0;
        List<TimedAdjustment> adjustments = adjustFile == null ? List.of() : readAdjustments(adjustFile, underlying);
        List<Double> strikes = export.spec().terms().values().stream().map(OptionPanelModel.Terms::strike)
            .distinct().sorted().toList();
        CentreAdjustment adjustment = null;
        int nextAdjust = 0;

        List<Map<String, Object>> daily = new ArrayList<>();
        int views = 0;
        String firstWarm = null;
        int day = 0;
        long frame = Long.MIN_VALUE;
        long frameTs = 0;
        int fillsAtDayStart = 0;
        int nextControl = 0;
        for (ReplayExport.Row row : export.rows()) {
            while (nextAdjust < adjustments.size() && adjustments.get(nextAdjust).atMs() <= row.ts()) {
                adjustment = adjustments.get(nextAdjust++).adjustment();
                centre.setAdjustment(adjustment);
            }
            while (nextControl < controls.size() && controls.get(nextControl).atMs() <= row.ts()) {
                engine.onLegControls(controls.get(nextControl++).controls());
                matcher.drain(engine);
            }
            if (row.frame() != frame) {
                if (frame != Long.MIN_VALUE) {
                    engine.onTimer(frameTs);
                    matcher.drain(engine);
                }
                frame = row.frame();
                frameTs = row.ts();
                if (row.tradingDay() != day) {
                    if (day != 0) {
                        daily.add(dayRow(day, engine, frameTs, matcher.fills().size() - fillsAtDayStart));
                        fillsAtDayStart = matcher.fills().size();
                    }
                    day = row.tradingDay();
                    matcher.newSession();
                    engine.blockOpens(day < tradeFrom);
                    Double s0 = preSettle.get(day);
                    if (s0 != null && s0 > 0) {
                        engine.onPoolAnchor(underlying, LocalDate.parse(String.valueOf(day), DAY), s0);
                    }
                }
                SurfaceCenter.View view;
                if (research == null) {
                    // the service publishes every minute; the strategy hears it whether or not the centre moved
                    centre.runCenter(frameTs);
                    CentreFrame published = centre.centreFrames(frameTs, ++seq).get(0);
                    view = published.view();
                    engine.onCentreFrame(underlying, view, new VolRevEngine.CentreUse(underlying,
                        published.adjustRevision(), published.seq(), frameTs), frameTs);
                    if (view != null && view.atMs() == lastViewAt) view = null;
                    if (view != null) lastViewAt = view.atMs();
                } else {
                    view = research.at(LocalDate.parse(String.valueOf(day), DAY), frameTs);
                    long revision = 0;
                    if (view != null && adjustment != null && adjustment.inForce(view.tradingDay())) {
                        view = adjustment.apply(view, strikes);
                        revision = adjustment.revision();
                    }
                    engine.onCentreFrame(underlying, view, new VolRevEngine.CentreUse(underlying, revision, ++seq,
                        frameTs), frameTs);
                }
                if (view != null) {
                    views++;
                    if (firstWarm == null && view.warm()) firstWarm = String.valueOf(view.tradingDay());
                }
                double bid = row.forward() - 0.5 * futTick;
                double ask = row.forward() + 0.5 * futTick;
                centre.onQuote(underlying, ReplayExport.quote(bid, ask, frameTs, row.tradingDay()), false, frameTs);
                matcher.onQuote(underlying, bid, ask, frameTs);
                engine.onQuote(underlying, bid, ask, frameTs);
                matcher.drain(engine);
            }
            centre.onQuote(row.code(), ReplayExport.quote(row.bid(), row.ask(), row.ts(), row.tradingDay()), false,
                row.ts());
            matcher.onQuote(row.code(), row.bid(), row.ask(), row.ts());
            engine.onQuote(row.code(), row.bid(), row.ask(), row.ts());
            matcher.drain(engine);
        }
        if (frame != Long.MIN_VALUE) {
            engine.onTimer(frameTs);
            matcher.drain(engine);
            engine.settleExpired(underlying);
            daily.add(dayRow(day, engine, frameTs, matcher.fills().size() - fillsAtDayStart));
        }
        return new Result(underlying, matcher.fills(), daily, alerts, engine.periodTotals(frameTs).get(underlying), views, firstWarm);
    }

    private static String underlyingOf(ReplayExport export) {
        for (ReplayExport.Row row : export.rows()) {
            String code = row.code();
            int at = code.lastIndexOf(row.call() ? 'C' : 'P');
            if (at > 0) return code.charAt(at - 1) == '-' ? code.substring(0, at - 1) : code.substring(0, at);
        }
        throw new IllegalArgumentException("export has no option rows");
    }

    private static Map<String, Object> dayRow(int day, VolRevEngine engine, long nowMs, int fills) {
        VolRevEngine.Totals totals = engine.periodTotals(nowMs).values().iterator().next();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("day", day);
        row.put("realized", round(totals.realized()));
        row.put("unrealized", round(totals.unrealized()));
        row.put("fees", round(totals.fees()));
        row.put("pnl", round(totals.pnl()));
        row.put("marked", totals.marked());
        row.put("fills", fills);
        row.put("positions", engine.positions());
        return row;
    }

    private static void write(Path out, Result result) throws IOException {
        Files.createDirectories(out);
        try (BufferedWriter writer = Files.newBufferedWriter(out.resolve("fills.csv"), StandardCharsets.UTF_8)) {
            writer.write("time,order_id,instrument,side,offset,price,qty,fee,kind\n");
            for (CrossMatcher.Fill fill : result.fills()) {
                String kind = fill.instrumentId().equals(result.underlying()) ? "HEDGE"
                    : "OPEN".equals(fill.offset()) ? "ENTRY" : "EXIT";
                writer.write(String.format(Locale.ROOT, "%s,%d,%s,%s,%s,%.4f,%d,%.4f,%s%n",
                    VolRevEngine.local(fill.timeMs()).format(TIME), fill.orderId(), fill.instrumentId(), fill.side(),
                    fill.offset(), fill.price(), fill.qty(), fill.fee(), kind));
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        VolRevEngine.Totals totals = result.totals();
        summary.put("realized", round(totals.realized()));
        summary.put("unrealized", round(totals.unrealized()));
        summary.put("fees", round(totals.fees()));
        summary.put("pnl", round(totals.pnl()));
        summary.put("fills", result.fills().size());
        summary.put("centreViews", result.centreViews());
        summary.put("centreWarmFrom", result.firstWarm());
        summary.put("days", result.days());
        summary.put("alerts", result.alerts());
        JSON.writeValue(out.resolve("summary.json").toFile(), summary);
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("unexpected argument " + args[i]);
            out.put(args[i].substring(2), args[i + 1]);
        }
        return out;
    }

    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("--" + key + " is required");
        return value;
    }
}
