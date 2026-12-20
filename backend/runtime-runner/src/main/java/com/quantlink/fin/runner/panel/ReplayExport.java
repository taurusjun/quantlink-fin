package com.quantlink.fin.runner.panel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.OptionPanelModel;
import com.quantlink.fin.runtime.panel.OptionQuote;
import com.quantlink.fin.runtime.panel.TradingSessions;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One export of {@code tools/market-data/export_panel_replay.py}: the L1 quotes
 * of a chain over one or more trading days, and the chain facts the control
 * plane would otherwise supply (expiry, calendar, intraday phases, the
 * options' price tick).
 *
 * <p>Historical data only. It drives the engine offline: the centre warm-up
 * ({@link CenterWarmupMain}) and the replay checks against the research. It is
 * never connected to a live panel.</p>
 */
public record ReplayExport(String chainId, LocalDate expiry, Set<LocalDate> calendar,
                    List<TradingSessions.Phase> phases, double optionTick, List<Row> rows) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /** One quote of one research snapshot; {@code frame} is unique across the export. */
    public record Row(long frame, long ts, int tradingDay, String code, boolean call, double strike,
               double bid, double ask, double forward) {
    }

    public static ReplayExport read(Path csv) throws IOException {
        ReplayExport meta = readMeta(csv);
        List<Row> rows = new ArrayList<>();
        // a few hundred codes repeat over millions of rows; keep one copy of each
        Map<String, String> codes = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            String line = reader.readLine();
            while ((line = reader.readLine()) != null) {
                Row row = parse(line, codes);
                if (row != null) rows.add(row);
            }
        }
        return new ReplayExport(meta.chainId(), meta.expiry(), meta.calendar(), meta.phases(),
            meta.optionTick(), rows);
    }

    /** The export's chain facts without its rows, for a reader that streams them. */
    public static ReplayExport readMeta(Path csv) throws IOException {
        Path metaPath = csv.resolveSibling(csv.getFileName() + ".meta.json");
        JsonNode meta = JSON.readTree(metaPath.toFile());
        Set<LocalDate> calendar = new LinkedHashSet<>();
        for (JsonNode day : meta.path("calendar")) calendar.add(LocalDate.parse(day.asText(), DAY));
        List<TradingSessions.Phase> phases = new ArrayList<>();
        for (JsonNode phase : meta.path("phases")) {
            phases.add(new TradingSessions.Phase(phase.path("type").asText(),
                LocalTime.parse(phase.path("start").asText()), LocalTime.parse(phase.path("end").asText()),
                phase.path("tradable").asBoolean()));
        }
        return new ReplayExport(meta.path("chainId").asText(), LocalDate.parse(meta.path("expiry").asText()),
            calendar, phases, meta.path("optionTick").asDouble(Double.NaN), List.of());
    }

    /** One CSV line of an export, or null for a malformed one; {@code codes} interns the contract codes. */
    static Row parse(String line, Map<String, String> codes) {
        String[] parts = line.split(",");
        if (parts.length != 9) return null;
        return new Row(Long.parseLong(parts[0]), Long.parseLong(parts[1]),
            Integer.parseInt(parts[2]), codes.computeIfAbsent(parts[3], code -> code),
            parts[4].equals("C"),
            Double.parseDouble(parts[5]), Double.parseDouble(parts[6]),
            Double.parseDouble(parts[7]), Double.parseDouble(parts[8]));
    }

    /** Every option the export quotes, as the chain's terms. */
    Map<String, OptionPanelModel.Terms> terms() {
        Map<String, OptionPanelModel.Terms> terms = new LinkedHashMap<>();
        for (Row row : rows) {
            terms.putIfAbsent(row.code(), new OptionPanelModel.Terms(row.code(), row.call(), row.strike()));
        }
        return terms;
    }

    public OptionPanelEngine.ChainSpec spec() {
        return new OptionPanelEngine.ChainSpec(chainId, terms(), expiry, phases, 5_000, optionTick);
    }

    /**
     * Feeds the export into {@code engine} in time order, publishing as the
     * live loop's clock would.
     *
     * <p>The live panel's centre runs on its own thread at every minute
     * boundary, so the centre's frame of minute {@code T} is taken at {@code T}
     * and sees the quotes stamped at or before it — the research's frame of
     * {@code T} is the same "as of" cut. The export only has rows when
     * something changed, so a quiet minute's first row can come tens of
     * seconds after {@code T}; every boundary the clock passes therefore runs
     * the centre at the boundary itself and publishes, and in between the
     * display is published once per {@code publishMs} of market time after a
     * frame is applied. The futures quote of each frame is its
     * forward ± half a point.</p>
     */
    void play(OptionPanelEngine engine, long publishMs, Publisher publisher) {
        long minute = OptionPanelEngine.CENTER_FRAME_MS;
        long lastPublish = Long.MIN_VALUE;
        long nextBoundary = Long.MIN_VALUE;
        int at = 0;
        while (at < rows.size()) {
            Row first = rows.get(at);
            if (nextBoundary == Long.MIN_VALUE) nextBoundary = Math.floorDiv(first.ts() + minute - 1, minute) * minute;
            // the centre's thread fires at every minute boundary the clock passes,
            // quiet minutes included, on the quotes as they stood
            while (nextBoundary < first.ts()) {
                centerTick(engine, nextBoundary, publisher);
                lastPublish = nextBoundary;
                nextBoundary += minute;
            }
            engine.onQuote(chainId, quote(first.forward() - 0.5, first.forward() + 0.5, first.ts(),
                first.tradingDay()), false, first.ts());
            while (at < rows.size() && rows.get(at).frame() == first.frame()) {
                Row row = rows.get(at++);
                engine.onQuote(row.code(), quote(row.bid(), row.ask(), row.ts(), row.tradingDay()),
                    false, row.ts());
            }
            if (first.ts() == nextBoundary) {
                // a frame stamped on the boundary is part of that minute
                centerTick(engine, nextBoundary, publisher);
                lastPublish = nextBoundary;
                nextBoundary += minute;
            } else if (lastPublish == Long.MIN_VALUE || first.ts() - lastPublish >= publishMs) {
                lastPublish = first.ts();
                publisher.published(first.ts(), engine.snapshot(first.ts()));
            }
        }
    }

    /** The centre's minute, then the publish that carries it. */
    private static void centerTick(OptionPanelEngine engine, long boundary, Publisher publisher) {
        engine.runCenter(boundary);
        publisher.published(boundary, engine.snapshot(boundary));
    }

    @FunctionalInterface
    interface Publisher {
        void published(long atMs, List<Map<String, Object>> snapshot);
    }

    public static OptionQuote quote(double bid, double ask, long atMs, int tradingDay) {
        return new OptionQuote(bid, 1, ask, 1, 0, 0, 0, 0, 0, atMs, tradingDay, 0);
    }
}
