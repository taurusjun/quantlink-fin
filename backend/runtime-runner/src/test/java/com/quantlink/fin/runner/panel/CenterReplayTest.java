package com.quantlink.fin.runner.panel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.center.CenterTrack;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * Replays several trading days of real quotes through the panel engine with
 * the scheme-D centre switched on, and writes every centre minute out for
 * {@code tools/market-data/center_replay_report.py} to set beside the
 * research's own centre of the same days.
 *
 * <p>The golden test proves the centre's arithmetic on the research's own
 * frames. This one proves the whole live path: quotes arriving one by one, the
 * engine picking its minute frames from them, the trading calendar, the day
 * rolls and the warm-up, the way the 190 panel will run it.</p>
 *
 * <pre>
 *   python tools/market-data/export_panel_replay.py --root &lt;research&gt; \
 *       --product pl --contract 2612 --days segment \
 *       --out backend/runtime-runner/build/replay/pl2612.csv
 *   QF_PANEL_CENTER_REPLAY=backend/runtime-runner/build/replay/pl2612.csv \
 *   QF_PANEL_CENTER_REPLAY_OUT=backend/runtime-runner/build/replay/pl2612.center.jsonl \
 *     ./gradlew :backend:runtime-runner:test --offline --tests '*CenterReplayTest*'
 * </pre>
 *
 * <p>Skipped without the export, so an ordinary build does not need it.</p>
 */
@EnabledIfSystemProperty(named = "panel.centerReplay", matches = ".+")
class CenterReplayTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    /** The display curve is not what is under test; once a minute is enough to draw it. */
    private static final long FIT_INTERVAL_MS = 60_000;
    private static final long PUBLISH_MS = 1_000;

    /** Writes one line per centre minute and counts what it saw. */
    private static final class Recorder {
        final BufferedWriter out;
        long lastCenterAt = Long.MIN_VALUE;
        int minutes;
        int ready;
        String lastStatus = "";
        final List<String> statuses = new ArrayList<>();
        double zMin = Double.POSITIVE_INFINITY;
        double zMax = Double.NEGATIVE_INFINITY;

        final OptionPanelEngine engine;
        final String chainId;
        CenterTrack.Outcome lastOutcome;

        Recorder(BufferedWriter out, OptionPanelEngine engine, String chainId) {
            this.out = out;
            this.engine = engine;
            this.chainId = chainId;
        }

        @SuppressWarnings("unchecked")
        void published(long atMs, List<Map<String, Object>> snapshot) {
            CenterTrack.Outcome outcome = engine.centerOutcome(chainId);
            if (outcome != null && outcome != lastOutcome) {
                lastOutcome = outcome;
                write(frameLine(Math.floorDiv(atMs, OptionPanelEngine.CENTER_FRAME_MS)
                    * OptionPanelEngine.CENTER_FRAME_MS, outcome.fit()));
            }
            Map<String, Object> chain = snapshot.get(0);
            Map<String, Object> center = (Map<String, Object>) chain.get("center");
            String status = String.valueOf(center.get("status"));
            if (!status.equals(lastStatus)) {
                statuses.add(status + "@" + atMs);
                lastStatus = status;
            }
            if (!(center.get("atMs") instanceof Long centerAt) || centerAt == lastCenterAt) return;
            lastCenterAt = centerAt;
            minutes++;
            if ("READY".equals(status)) ready++;
            double z = ((Number) center.get("z")).doubleValue();
            zMin = Math.min(zMin, z);
            zMax = Math.max(zMax, z);
            write(line(chain, center));
        }

        /** The centre's own frame of one grid minute: what went into the EMA, if anything. */
        private static Map<String, Object> frameLine(long gridMs, InstantCurve.Result fit) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("kind", "frame");
            line.put("atMs", gridMs);
            line.put("hasData", fit != null);
            if (fit != null) {
                line.put("valid", fit.valid());
                line.put("normal", fit.valid() && fit.normal());
                line.put("alpha", fit.alpha());
                line.put("thin", fit.thin());
                line.put("medianSpread", fit.medianSpread());
                line.put("medianSpreadCap", fit.medianSpreadCap());
                line.put("liquid", List.of(fit.liquidPoints(), fit.liquidLeft(), fit.liquidRight(),
                    fit.pointsAtm(), fit.pointsInDomain()));
                line.put("instant", fit.valid() ? fit.instant() : null);
            }
            return line;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> line(Map<String, Object> chain, Map<String, Object> center) {
            Map<String, Object> line = new LinkedHashMap<>(center);
            line.put("kind", "center");
            line.remove("k");
            line.remove("strikes");
            Map<String, Object> fit = (Map<String, Object>) chain.get("fit");
            if (fit != null && Boolean.TRUE.equals(fit.get("fitted"))) {
                Map<String, Object> curve = new LinkedHashMap<>();
                curve.put("atMs", fit.get("atMs"));
                curve.put("normal", fit.get("normal"));
                curve.put("forward", fit.get("forward"));
                curve.put("k", fit.get("k"));
                curve.put("instant", fit.get("instant"));
                line.put("fit", curve);
            }
            List<List<Object>> quotes = new ArrayList<>();
            for (Map<String, Object> option : (List<Map<String, Object>>) chain.get("options")) {
                if (option.get("bidVol") == null && option.get("askVol") == null) continue;
                List<Object> quote = new ArrayList<>(4);
                quote.add(option.get("strike"));
                quote.add(Boolean.TRUE.equals(option.get("call")) ? 1 : 0);
                quote.add(option.get("bidVol"));
                quote.add(option.get("askVol"));
                quotes.add(quote);
            }
            line.put("quotes", quotes);
            return line;
        }

        void write(Object value) {
            try {
                out.write(JSON.writeValueAsString(value));
                out.newLine();
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
    }

    @Test
    void theCentreRunsOverSeveralDaysOfRealQuotes() throws Exception {
        ReplayExport export = ReplayExport.read(Path.of(System.getProperty("panel.centerReplay")));
        Path target = Path.of(System.getProperty("panel.centerReplayOut"));
        Files.createDirectories(target.toAbsolutePath().getParent());
        List<ReplayExport.Row> rows = export.rows();
        assertTrue(rows.size() > 10_000, "the export looks empty: " + rows.size());

        OptionPanelEngine engine = new OptionPanelEngine(List.of(export.spec()), 0.0,
            export.calendar(), rows.get(0).ts(), FIT_INTERVAL_MS, CenterStore.none());
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, rows.get(0).ts());

        Recorder recorder;
        try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            recorder = new Recorder(out, engine, export.chainId());
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("chainId", export.chainId());
            header.put("expiry", export.expiry().toString());
            header.put("k", SurfaceCenter.KGRID);
            recorder.write(header);
            export.play(engine, PUBLISH_MS, recorder::published);
        }

        System.out.printf("centre replay %s: %d quotes, %d centre minutes (%d READY), z %.3f..%.3f%n"
                + "  status changes %s%n  -> %s%n",
            export.chainId(), rows.size(), recorder.minutes, recorder.ready,
            recorder.zMin, recorder.zMax, recorder.statuses, target.toAbsolutePath());

        assertTrue(recorder.minutes > 200, "too few centre minutes: " + recorder.minutes);
        assertEquals("READY", recorder.lastStatus, "the centre never warmed up");
        assertTrue(recorder.zMin >= 1.645 - 1e-9 && recorder.zMax <= 8 + 1e-9,
            "z left its clip: " + recorder.zMin + ".." + recorder.zMax);
    }
}
