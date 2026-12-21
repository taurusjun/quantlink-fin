package com.quantlink.fin.runner.panel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.quantlink.fin.runtime.quote.QuoteCenterFeed;

/**
 * Replays a whole trading day of one product through the panel, tick by tick,
 * and reports what the curve did.
 *
 * <p>The golden test pins twelve frames down against the reference; this one
 * checks the things only a day can show: that the warm start does not drift,
 * that the gate does not reject everything (or nothing), and that the residual
 * actually moves the curve onto the market rather than away from it.</p>
 *
 * <p>Real quotes, not synthetic: the CSV comes from
 * {@code tools/market-data/export_panel_replay.py}, which reshapes one day of
 * the research L1 snapshots. ClickHouse would be the natural source, but its
 * port is bound to loopback on the 190 host and this workstation cannot open
 * the tunnel, so the same session is taken from the research export.</p>
 *
 * <pre>
 *   python tools/market-data/export_panel_replay.py --root &lt;research&gt; \
 *       --product al --contract 2610 --days 20260825 \
 *       --out backend/runtime-runner/build/replay/al2610_20260825.csv
 *   ./gradlew :backend:runtime-runner:test --offline \
 *       -Dpanel.replay=backend/runtime-runner/build/replay/al2610_20260825.csv \
 *       --tests '*InstantCurveReplayTest*'
 * </pre>
 *
 * <p>Without the system property the test is skipped, so a normal build does
 * not need the multi-megabyte export.</p>
 */
@EnabledIfSystemProperty(named = "panel.replay", matches = ".+")
class InstantCurveReplayTest {
    /** A curve every half minute keeps the replay quick while still spanning the session. */
    private static final long FIT_INTERVAL_MS = 30_000;
    private static final long PUBLISH_MS = 1_000;

    /** What the replay saw of the display curve, fit by fit. */
    private static final class Seen {
        int published;
        int fits;
        int normal;
        int gated;
        int shrunk;
        final List<Double> improvement = new ArrayList<>();
        double largestResidual;
        double atTheMoneyMin = Double.POSITIVE_INFINITY;
        double atTheMoneyMax;
        long lastFitAt = Long.MIN_VALUE;
        Map<String, Object> lastFit;

        void published(List<Map<String, Object>> snapshot) {
            published++;
            Map<String, Object> fit = fitOf(snapshot);
            if (fit == null || fit.get("atMs") == null || (Long) fit.get("atMs") == lastFitAt) return;
            lastFitAt = (Long) fit.get("atMs");
            fits++;
            if (Boolean.TRUE.equals(fit.get("normal"))) normal++;
            if (Boolean.TRUE.equals(fit.get("residualOff"))) gated++;
            if ((Double) fit.get("alpha") < 1.0) shrunk++;
            double gain = residualGain(fit, snapshot);
            if (!Double.isNaN(gain)) improvement.add(gain);
            if (Boolean.TRUE.equals(fit.get("normal"))) {
                double[] r = (double[]) fit.get("raw");
                double[] i2 = (double[]) fit.get("instant");
                double maxDelta = 0;
                for (int k = 0; k < r.length; k++) {
                    maxDelta = Math.max(maxDelta, Math.abs(i2[k] - r[k]));
                }
                largestResidual = Math.max(largestResidual, maxDelta);
                // the skeleton at the money must stay a vol, all day:
                // a warm-start drift would show up here first
                int atTheMoney = r.length / 2;
                atTheMoneyMin = Math.min(atTheMoneyMin, r[atTheMoney]);
                atTheMoneyMax = Math.max(atTheMoneyMax, r[atTheMoney]);
            }
            lastFit = fit;
        }
    }

    @Test
    void aFullDayOfQuotesProducesAUsableCurve() throws Exception {
        Path source = Path.of(System.getProperty("panel.replay"));
        ReplayExport export = ReplayExport.read(source);
        List<ReplayExport.Row> rows = export.rows();
        assertTrue(rows.size() > 1_000, "the export looks empty: " + rows.size());

        OptionPanelEngine engine = new OptionPanelEngine(List.of(export.spec()), 0.0,
            export.calendar(), rows.get(0).ts(), FIT_INTERVAL_MS, CenterStore.none());
        engine.onFeed(QuoteCenterFeed.State.UP, "", 1, rows.get(0).ts());

        Seen seen = new Seen();
        export.play(engine, PUBLISH_MS, (atMs, snapshot) -> seen.published(snapshot));
        long frames = rows.get(rows.size() - 1).frame() + 1;
        int published = seen.published;
        int fits = seen.fits;
        int normal = seen.normal;
        int gated = seen.gated;
        int shrunk = seen.shrunk;
        List<Double> improvement = seen.improvement;
        double largestResidual = seen.largestResidual;
        double atTheMoneyMin = seen.atTheMoneyMin;
        double atTheMoneyMax = seen.atTheMoneyMax;
        Map<String, Object> lastFit = seen.lastFit;

        double medianGain = improvement.isEmpty() ? Double.NaN : median(improvement);
        double lowGain = improvement.isEmpty() ? Double.NaN : percentile(improvement, 0.10);
        System.out.printf(
            "replay %s: %d quotes, %d frames, %d publishes, %d fits (%d normal, %d gated, "
                + "%d shrunk)%n  residual gain median %.4f (p10 %.4f) vol, largest move %.4f vol, "
                + "ATM skeleton %.3f..%.3f%n",
            source.getFileName(), rows.size(), frames, published, fits, normal, gated,
            shrunk, medianGain, lowGain, largestResidual, atTheMoneyMin, atTheMoneyMax);

        assertTrue(fits >= 50, "too few curves: " + fits);
        assertTrue(normal >= fits / 4, "gate rejected too much: " + normal + "/" + fits);
        assertTrue(gated > 0, "the replay never exercised the gated path");
        assertTrue(shrunk > 0, "the replay never exercised the shrink path");
        assertTrue(medianGain > 0,
            "the residual should move the curve onto the market, gained " + medianGain);
        assertTrue(lowGain > -0.002,
            "the residual should not hurt a normal frame: p10 gain " + lowGain);
        assertTrue(largestResidual > 0.0005 && largestResidual < 0.05,
            "the residual is applied but should stay small, largest " + largestResidual);
        assertTrue(atTheMoneyMin > 0.05 && atTheMoneyMax < 1.0,
            "the skeleton ran away: ATM " + atTheMoneyMin + ".." + atTheMoneyMax);
        assertNotNull(lastFit);
    }

    /**
     * How much closer to the market's own mid vol the instant curve sits than
     * the skeleton, in vol: positive means the residual helped.
     *
     * <p>The target has to be the merged call/put quote, not the mid-price vol:
     * the fit regresses onto the intersection of the two sides, and the two
     * differ by a few tenths of a vol point, which would swamp a comparison
     * against the wrong one.</p>
     */
    @SuppressWarnings("unchecked")
    private static double residualGain(Map<String, Object> fit, List<Map<String, Object>> snapshot) {
        if (fit == null || !Boolean.TRUE.equals(fit.get("normal"))) return Double.NaN;
        if (!(fit.get("forward") instanceof Number forwardNumber)) return Double.NaN;
        double forward = forwardNumber.doubleValue();
        double[] strikes = (double[]) fit.get("strikes");
        double[] raw = (double[]) fit.get("raw");
        double[] instant = (double[]) fit.get("instant");
        List<Map<String, Object>> options = (List<Map<String, Object>>) snapshot.get(0).get("options");

        Map<Double, List<Map<String, Object>>> byStrike = new LinkedHashMap<>();
        for (Map<String, Object> option : options) {
            double strike = ((Number) option.get("strike")).doubleValue();
            if (strike > forward * Math.exp(0.10) || strike < forward * Math.exp(-0.10)) continue;
            byStrike.computeIfAbsent(strike, k -> new ArrayList<>()).add(option);
        }
        double rawError = 0;
        double instantError = 0;
        int used = 0;
        for (Map.Entry<Double, List<Map<String, Object>>> entry : byStrike.entrySet()) {
            double bid = Double.NEGATIVE_INFINITY;
            double ask = Double.POSITIVE_INFINITY;
            boolean hasCall = false;
            boolean hasPut = false;
            for (Map<String, Object> option : entry.getValue()) {
                if (!(option.get("bidVol") instanceof Number bidVol)) continue;
                if (!(option.get("askVol") instanceof Number askVol)) continue;
                bid = Math.max(bid, bidVol.doubleValue());
                ask = Math.min(ask, askVol.doubleValue());
                if (Boolean.TRUE.equals(option.get("call"))) hasCall = true; else hasPut = true;
            }
            if (!hasCall || !hasPut || !(ask > bid)) continue;
            double target = 0.5 * (bid + ask);
            double rawAt = interpolate(strikes, raw, entry.getKey());
            double instantAt = interpolate(strikes, instant, entry.getKey());
            if (Double.isNaN(rawAt) || Double.isNaN(instantAt)) continue;
            rawError += Math.abs(rawAt - target);
            instantError += Math.abs(instantAt - target);
            used++;
        }
        if (used == 0) return Double.NaN;
        return (rawError - instantError) / used;
    }

    private static double interpolate(double[] xs, double[] ys, double x) {
        if (x < xs[0] || x > xs[xs.length - 1]) return Double.NaN;
        int at = Arrays.binarySearch(xs, x);
        if (at >= 0) return ys[at];
        int insert = -at - 1;
        if (insert == 0 || insert == xs.length) return Double.NaN;
        double span = xs[insert] - xs[insert - 1];
        double fraction = span == 0 ? 0 : (x - xs[insert - 1]) / span;
        return ys[insert - 1] + fraction * (ys[insert] - ys[insert - 1]);
    }

    private static double percentile(List<Double> values, double fraction) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compare);
        int index = (int) Math.round(fraction * (sorted.size() - 1));
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compare);
        int mid = sorted.size() / 2;
        return sorted.size() % 2 == 0
            ? 0.5 * (sorted.get(mid - 1) + sorted.get(mid)) : sorted.get(mid);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fitOf(List<Map<String, Object>> snapshot) {
        return (Map<String, Object>) snapshot.get(0).get("fit");
    }
}
