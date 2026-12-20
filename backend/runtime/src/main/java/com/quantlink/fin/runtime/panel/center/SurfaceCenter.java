package com.quantlink.fin.runtime.panel.center;

import com.quantlink.fin.runtime.panel.fit.CResidual;
import com.quantlink.fin.runtime.panel.fit.InstantCurve;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * The scheme-D centre and its band calibration, frame by frame: the port of
 * the research's {@code scripts/d_build_v3.py::stage_b34} (m17, {@code _B34_VER=5}).
 *
 * <p><b>Centre</b> ({@code center_all}): one EMA in IV space on the fixed
 * 161-point {@code ln(K/F)} grid, updated by every frame whose SVI fit
 * converged — a frame without a residual moves it with its plain skeleton —
 * and seeded by the first such frame:</p>
 * <pre>
 *   centre_t = (1 - beta) centre_{t-1} + beta instant_t,   beta = 1 - 2^(-dt/HL)
 * </pre>
 * <p>{@code dt} is in trading seconds ({@link ProductSessions#sessionSeconds}
 * plus whole trading days), {@code HL} one trading day of the product.</p>
 *
 * <p><b>Calibration samples</b>: every normal frame whose residual was fitted
 * leaves one {@link CenterRecord}, taken against the centre after this frame's
 * update.</p>
 *
 * <p><b>Band</b>: recalibrated at the first frame of every five-minute block of
 * the wall clock (and of every trading day), from the records strictly before
 * that frame: today's so far and those of the previous {@code N_ROLL - 2}
 * trading days. That is two full days plus today, exactly the research's
 * {@code r.di > di - (N_ROLL - 1)} window, although the research names it a
 * four-day window. Frames inside a block reuse the block's calibration, so the
 * band is causal and moves in steps.</p>
 *
 * <p>Frames are expected on the research's 60 s grid; a frame without market
 * data still opens a block.</p>
 */
public final class SurfaceCenter {
    /** The centre's grid, {@code ln(0.80)} to {@code ln(1.20)}, 161 points. */
    public static final double[] KGRID = CResidual.kgrid();
    static final double BLOCK_S = 300.0;
    static final int N_ROLL = 4;
    /** Trading days a seeded centre accumulates before the research would trade on it. */
    public static final int WARMUP_DAYS = 4;

    /**
     * One grid frame.
     *
     * @param local      exchange-local wall time of the grid point
     * @param atMs       the same instant, epoch milliseconds
     * @param tradingDay the trading day the frame belongs to
     * @param dayOrdinal index of that day in the trading calendar
     * @param forward    futures mid, NaN when the frame had no data
     * @param fit        the frame's instant curve, null when the frame had no data
     */
    public record Frame(LocalDateTime local, long atMs, LocalDate tradingDay, int dayOrdinal,
                        double tau, double forward, InstantCurve.Result fit) {
        boolean hasData() {
            return fit != null;
        }
    }

    /** What the centre publishes after a frame with data. */
    public record View(long atMs, LocalDate tradingDay, double tau, double forward,
                       double[] center, BandProfile profile, LocalDate seedDay, boolean warm,
                       int records, StrikeOffsets adjust) {
        public View {
            if (adjust == null) throw new IllegalArgumentException("adjust is required; StrikeOffsets.NONE for none");
        }

        /**
         * The centre at one contract: the fitted curve at {@code ln(K/F)} plus the manual offset at
         * {@code strike} (docs/architecture/33 §5). Every reader of the centre goes through here.
         */
        public double centerAt(double logMoneyness, double strike) {
            return CenterBand.centerAt(center, logMoneyness) + adjust.at(strike);
        }

        public View withAdjust(StrikeOffsets offsets) {
            return new View(atMs, tradingDay, tau, forward, center, profile, seedDay, warm, records, offsets);
        }
    }

    /**
     * Everything that has to survive a restart. {@code prevValidDay} and
     * {@code prevValidSeconds} place the last update on the session clock;
     * the calendar turns them back into trading seconds on restore.
     */
    public record State(double[] center, LocalDate seedDay, LocalDate prevValidDay,
                        double prevValidSeconds, List<CenterRecord> records) {
    }

    private record Entry(int ordinal, CenterRecord record) {
    }

    private final ProductSessions sessions;
    private final double floorLoo;
    private final double floorLag;
    private double[] center;
    private LocalDate seedDay;
    private int seedOrdinal;
    private LocalDate prevValidDay;
    private double prevValidSeconds = Double.NaN;
    private double prevValidTs = Double.NaN;
    private final List<Entry> records = new ArrayList<>();
    private int blockOrdinal = Integer.MIN_VALUE;
    private long block = Long.MIN_VALUE;
    private BandProfile profile;

    /**
     * @param sigmaIv the product's IV-change prior in decimals; it sets the floors
     */
    public SurfaceCenter(ProductSessions sessions, double sigmaIv) {
        this.sessions = sessions;
        this.floorLoo = BandCalibration.floorLoo(sigmaIv);
        this.floorLag = BandCalibration.floorLag(sigmaIv);
    }

    public double floorLoo() {
        return floorLoo;
    }

    public double floorLag() {
        return floorLag;
    }

    public ProductSessions sessions() {
        return sessions;
    }

    /** Advances by one grid frame; returns the view when the frame had data and the centre exists. */
    public View step(Frame frame) {
        int ordinal = frame.dayOrdinal();
        long blockOfDay = (frame.local().toLocalTime().toSecondOfDay()) / (long) BLOCK_S;
        if (ordinal != blockOrdinal || blockOfDay != block) {
            blockOrdinal = ordinal;
            block = blockOfDay;
            records.removeIf(entry -> entry.ordinal() <= ordinal - (N_ROLL - 1));
            List<CenterRecord> window = new ArrayList<>();
            for (Entry entry : records) {
                boolean earlierDay = entry.ordinal() > ordinal - (N_ROLL - 1) && entry.ordinal() < ordinal;
                boolean earlierToday = entry.ordinal() == ordinal && entry.record().atMs() < frame.atMs();
                if (earlierDay || earlierToday) window.add(entry.record());
            }
            profile = BandCalibration.calibrate(window, floorLoo, floorLag);
        }

        InstantCurve.Result fit = frame.fit();
        boolean valid = fit != null && fit.valid();
        boolean normal = valid && fit.normal();
        double seconds = sessions.sessionSeconds(frame.local());
        double ts = seconds + ordinal * sessions.daySeconds();
        double dt = Double.isFinite(prevValidTs) ? ts - prevValidTs : 0.0;
        double beta = Math.max(0.0, Math.min(1.0, alphaOfDt(Math.max(dt, 0.0), sessions.halfLifeSeconds())));
        if (valid) {
            double[] instant = fit.instant();
            if (center == null) {
                center = instant.clone();
                seedDay = frame.tradingDay();
                seedOrdinal = ordinal;
            } else {
                double[] next = new double[center.length];
                for (int i = 0; i < center.length; i++) {
                    next[i] = (1.0 - beta) * center[i] + beta * instant[i];
                }
                center = next;
            }
            prevValidTs = ts;
            prevValidDay = frame.tradingDay();
            prevValidSeconds = seconds;
        }
        if (normal && center != null && fit.domainKs().length > 0) {
            records.add(new Entry(ordinal, record(frame, fit)));
        }
        if (!frame.hasData() || center == null) return null;
        return new View(frame.atMs(), frame.tradingDay(), frame.tau(), frame.forward(),
            center.clone(), profile, seedDay, ordinal - seedOrdinal >= WARMUP_DAYS,
            records.size(), StrikeOffsets.NONE);
    }

    private CenterRecord record(Frame frame, InstantCurve.Result fit) {
        double[] ks = fit.domainKs();
        double[] x = new double[ks.length];
        double[] d = new double[ks.length];
        double[] m = new double[ks.length];
        double sqrtTau = Math.sqrt(Math.max(frame.tau(), 1e-12));
        for (int i = 0; i < ks.length; i++) {
            double centerAt = CenterMath.interp(ks[i], KGRID, center);
            double instantAt = CenterMath.interp(ks[i], KGRID, fit.instant());
            x[i] = ks[i] / sqrtTau;
            d[i] = instantAt - centerAt;
            m[i] = fit.domainIvs()[i] - centerAt;
        }
        return new CenterRecord(frame.tradingDay(), frame.atMs(), frame.tau(), x, d,
            fit.domainLoo().clone(), m);
    }

    /** {@code live_smile.alpha_of_dt}: {@code 1 - 2^(-dt/hl)}, zero for a non-positive step. */
    static double alphaOfDt(double dt, double halfLife) {
        if (dt <= 0 || halfLife <= 0) return 0.0;
        return 1.0 - Math.pow(2.0, -dt / halfLife);
    }

    /** The state to persist; null before the centre was ever seeded. */
    public State state() {
        if (center == null) return null;
        List<CenterRecord> kept = new ArrayList<>(records.size());
        for (Entry entry : records) kept.add(entry.record());
        return new State(center.clone(), seedDay, prevValidDay, prevValidSeconds, kept);
    }

    /**
     * Restores a persisted state with the current calendar. Records of days the
     * calendar no longer places are dropped; a centre whose last update the
     * calendar cannot place is not restored, since its decay would be unknown.
     *
     * @return false when nothing was restored
     */
    public boolean restore(State state, ToIntFunction<LocalDate> ordinalOf) {
        if (state == null || state.center() == null || state.center().length != KGRID.length) {
            return false;
        }
        int prevOrdinal = ordinalOf.applyAsInt(state.prevValidDay());
        int seed = ordinalOf.applyAsInt(state.seedDay());
        if (prevOrdinal < 0) return false;
        center = state.center().clone();
        seedDay = state.seedDay();
        // a seed day older than the calendar is at least as old as its first day
        seedOrdinal = seed < 0 ? Integer.MIN_VALUE / 2 : seed;
        prevValidDay = state.prevValidDay();
        prevValidSeconds = state.prevValidSeconds();
        prevValidTs = prevValidSeconds + prevOrdinal * sessions.daySeconds();
        records.clear();
        for (CenterRecord record : state.records()) {
            int ordinal = ordinalOf.applyAsInt(record.tradingDay());
            if (ordinal >= 0) records.add(new Entry(ordinal, record));
        }
        blockOrdinal = Integer.MIN_VALUE;
        block = Long.MIN_VALUE;
        profile = null;
        return true;
    }
}
