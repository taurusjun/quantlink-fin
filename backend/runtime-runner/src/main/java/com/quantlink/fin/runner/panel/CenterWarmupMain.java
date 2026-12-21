package com.quantlink.fin.runner.panel;

import com.quantlink.fin.runtime.panel.center.CenterTrack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * Builds a chain's quote centre from historical quotes and writes it where the
 * panel restores it from, so a panel that goes live starts on a READY centre
 * instead of four trading days of WARMING.
 *
 * <p>The centre needs four trading days of frames before it is tradable: a
 * one-trading-day EMA, and a band calibrated on the two days before today. The
 * warm-up feeds the last days of an export of
 * {@code tools/market-data/export_panel_replay.py} through the same engine,
 * on the same minute clock, as the live panel, and saves the result as the
 * chain's {@code center-<chain>.json} in the panel's
 * {@code QF_PANEL_CENTER_DIR}. The panel's first save afterwards also backs
 * it up to the live database.</p>
 *
 * <pre>
 *   java -cp 'runtime-runner/lib/*' com.quantlink.fin.runner.panel.CenterWarmupMain \
 *       &lt;export.csv&gt; &lt;QF_PANEL_CENTER_DIR&gt;
 * </pre>
 *
 * <p>The export must end on the trading day before the panel goes live: the
 * panel only restores a centre whose last frame is on its trading calendar,
 * and the EMA treats the time in between as one long step.</p>
 */
public final class CenterWarmupMain {
    /** The display side runs as it would live; it does not change the centre. */
    private static final long PUBLISH_MS = 1_000;
    /** The display curve is refitted once a minute here: nobody looks at it, and it never feeds the centre. */
    private static final long FIT_INTERVAL_MS = 60_000;

    private CenterWarmupMain() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: CenterWarmupMain <export.csv> <centre directory>");
            System.exit(2);
        }
        Path csv = Path.of(args[0]);
        Path directory = Path.of(args[1]);
        Summary summary = warmUp(csv, directory);
        System.out.println("[warmup] " + summary.chainId() + ": " + summary.quotes() + " quotes, "
            + summary.days() + " trading days -> " + summary.file());
        System.out.println("[warmup] last frame " + (summary.lastFrame() instanceof Number at
                ? Instant.ofEpochMilli(at.longValue()) : "none") + ", status " + summary.status()
            + ", seeded " + summary.seedDay() + ", " + summary.records() + " band samples");
        if (!"READY".equals(summary.status())) {
            System.out.println("[warmup] the centre is not READY: the export needs four trading days of quotes");
        }
    }

    /** What the warm-up left behind. */
    record Summary(String chainId, int quotes, int days, Path file, Object lastFrame, Object status,
                   Object seedDay, Object records) {
    }

    /** Runs the export through a fresh engine and saves its centre under {@code directory}. */
    static Summary warmUp(Path csv, Path directory) throws Exception {
        ReplayExport export = ReplayExport.read(csv);
        if (export.rows().isEmpty()) throw new IllegalArgumentException("no quotes in " + csv);
        CenterStore.JsonFiles files = new CenterStore.JsonFiles(directory);
        // a warm-up starts from nothing: whatever is in the directory is replaced, not continued
        CenterStore fresh = new CenterStore() {
            @Override
            public CenterTrack.State load(String chainId) {
                return null;
            }

            @Override
            public void save(String chainId, CenterTrack.State state) {
                files.save(chainId, state);
            }
        };
        long start = export.rows().get(0).ts();
        OptionPanelEngine engine = new OptionPanelEngine(List.of(export.spec()), 0.0, export.calendar(),
            start, FIT_INTERVAL_MS, fresh);
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, start);
        AtomicReference<List<Map<String, Object>>> last = new AtomicReference<>();
        export.play(engine, PUBLISH_MS, (atMs, snapshot) -> last.set(snapshot));
        engine.saveCenters();

        List<Map<String, Object>> chains = last.get();
        @SuppressWarnings("unchecked")
        Map<String, Object> center = chains == null || chains.isEmpty() ? Map.of()
            : (Map<String, Object>) chains.get(0).get("center");
        Path file = files.file(export.chainId());
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("no centre was built: " + center.get("status") + " " + center.get("error"));
        }
        long days = export.rows().stream().mapToInt(ReplayExport.Row::tradingDay).distinct().count();
        return new Summary(export.chainId(), export.rows().size(), (int) days, file, center.get("atMs"),
            center.get("status"), center.get("seedDay"), center.get("records"));
    }
}
