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
 * plane would otherwise supply (expiry, calendar, intraday phases).
 */
record ReplayExport(String chainId, LocalDate expiry, Set<LocalDate> calendar,
                    List<TradingSessions.Phase> phases, List<Row> rows) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    /** One quote of one research snapshot; {@code frame} is unique across the export. */
    record Row(long frame, long ts, int tradingDay, String code, boolean call, double strike,
               double bid, double ask, double forward) {
    }

    static ReplayExport read(Path csv) throws IOException {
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
        List<Row> rows = new ArrayList<>();
        // a few hundred codes repeat over millions of rows; keep one copy of each
        Map<String, String> codes = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            String line = reader.readLine();
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split(",");
                if (parts.length != 9) continue;
                rows.add(new Row(Long.parseLong(parts[0]), Long.parseLong(parts[1]),
                    Integer.parseInt(parts[2]), codes.computeIfAbsent(parts[3], code -> code),
                    parts[4].equals("C"),
                    Double.parseDouble(parts[5]), Double.parseDouble(parts[6]),
                    Double.parseDouble(parts[7]), Double.parseDouble(parts[8])));
            }
        }
        return new ReplayExport(meta.path("chainId").asText(), LocalDate.parse(meta.path("expiry").asText()),
            calendar, phases, rows);
    }

    /** Every option the export quotes, as the chain's terms. */
    Map<String, OptionPanelModel.Terms> terms() {
        Map<String, OptionPanelModel.Terms> terms = new LinkedHashMap<>();
        for (Row row : rows) {
            terms.putIfAbsent(row.code(), new OptionPanelModel.Terms(row.code(), row.call(), row.strike()));
        }
        return terms;
    }

    OptionPanelEngine.ChainSpec spec() {
        return new OptionPanelEngine.ChainSpec(chainId, terms(), expiry, phases, 5_000);
    }

    /**
     * Feeds the export into {@code engine} in time order, publishing as the
     * live loop's clock would.
     *
     * <p>The live panel publishes every second whether or not a quote came,
     * so the centre's frame of minute {@code T} is taken at {@code T} and sees
     * the quotes stamped at or before it — the research's frame of {@code T}
     * is the same "as of" cut. The export only has rows when something
     * changed, so a quiet minute's first row can come tens of seconds after
     * {@code T}; publishing only at rows would hand the centre quotes from
     * after its minute. Every minute boundary is therefore published at the
     * boundary itself, and in between once per {@code publishMs} of market
     * time after a frame is applied. The futures quote of each frame is its
     * forward ± half a point.</p>
     */
    void play(OptionPanelEngine engine, long publishMs, Publisher publisher) {
        long minute = OptionPanelEngine.CENTER_FRAME_MS;
        long lastPublish = Long.MIN_VALUE;
        long lastBoundary = Long.MIN_VALUE;
        int at = 0;
        while (at < rows.size()) {
            Row first = rows.get(at);
            long boundary = Math.floorDiv(first.ts(), minute) * minute;
            // the clock passed minutes before this frame arrived, quiet ones included:
            // publish each as it stood
            if (lastPublish != Long.MIN_VALUE) {
                long last = first.ts() > boundary ? boundary : boundary - minute;
                for (long tick = lastBoundary + minute; tick <= last; tick += minute) {
                    lastBoundary = tick;
                    lastPublish = tick;
                    publisher.published(tick, engine.snapshot(tick));
                }
            }
            engine.onQuote(chainId, quote(first.forward() - 0.5, first.forward() + 0.5, first.ts(),
                first.tradingDay()), false, first.ts());
            while (at < rows.size() && rows.get(at).frame() == first.frame()) {
                Row row = rows.get(at++);
                engine.onQuote(row.code(), quote(row.bid(), row.ask(), row.ts(), row.tradingDay()),
                    false, row.ts());
            }
            boolean onBoundary = first.ts() == boundary && boundary > lastBoundary;
            if (onBoundary || lastPublish == Long.MIN_VALUE || first.ts() - lastPublish >= publishMs) {
                // a publish inside a minute settles that minute's frame; the clock never runs back
                lastBoundary = Math.max(lastBoundary, boundary);
                lastPublish = first.ts();
                publisher.published(first.ts(), engine.snapshot(first.ts()));
            }
        }
    }

    @FunctionalInterface
    interface Publisher {
        void published(long atMs, List<Map<String, Object>> snapshot);
    }

    private static OptionQuote quote(double bid, double ask, long atMs, int tradingDay) {
        return new OptionQuote(bid, 1, ask, 1, 0, 0, 0, 0, 0, atMs, tradingDay, 0);
    }
}
