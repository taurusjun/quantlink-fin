package com.quantlink.fin.runner.volrev;

import com.quantlink.fin.runner.panel.CenterStore;
import com.quantlink.fin.runtime.panel.center.CenterTrack;
import com.quantlink.fin.runtime.panel.center.IvPrior;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.runtime.panel.fit.FitConfig;
import com.quantlink.fin.runtime.panel.fit.SmilePoint;
import com.quantlink.fin.runtime.panel.fit.SmilePoints;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One chain's quote centre, fed on the research's one-minute grid: the same
 * {@link CenterTrack} the option panel runs, with its own state file so the
 * strategy never depends on the panel being up.
 *
 * <p>The market-data thread writes the book ({@link #onQuote}); the centre
 * thread reads it once a minute ({@link #runDue}). Each option quote is kept
 * with the futures mid it arrived under, as the research builds its frames.</p>
 */
final class ChainCenter {
    static final long FRAME_MS = 60_000;
    static final long SAVE_MS = 300_000;
    static final int CATCH_UP_MAX = 120;

    private record Book(double bid, double ask, double forward) {
    }

    private final String underlying;
    private final LocalDate expiry;
    private final TradingDayClock clock;
    private final CenterTrack track;
    private final CenterStore store;
    /** Insertion order is the order contracts first quoted in the day, as the panel keeps it. */
    private final Map<String, Book> book = new LinkedHashMap<>();
    private final Map<String, VolRevEngine.OptionTerm> terms = new LinkedHashMap<>();
    private double futBid;
    private double futAsk;
    private long futAtMs;
    private LocalDate bookDay;
    private long frameAt = Long.MIN_VALUE;
    private long savedBlock = Long.MIN_VALUE;

    ChainCenter(String underlying, String product, LocalDate expiry, TradingDayClock clock, CenterStore store) {
        this.underlying = underlying;
        this.expiry = expiry;
        this.clock = clock;
        this.store = store;
        this.track = new CenterTrack(product, IvPrior.bundled());
        CenterTrack.State state = store.load(underlying);
        if (state != null && !track.restore(state, clock::ordinal)) {
            System.out.println("[volrev] centre of " + underlying
                + " not restored: its last update is outside the trading calendar; reseeding");
        }
    }

    String underlying() {
        return underlying;
    }

    /** From the market-data thread. */
    synchronized void onQuote(String instrumentId, double bid, double ask, long nowMs) {
        LocalDate day = clock.tradingDayOf(VolRevEngine.local(nowMs));
        if (day != null && !day.equals(bookDay)) {
            bookDay = day;
            book.clear();
        }
        if (instrumentId.equals(underlying)) {
            futBid = bid;
            futAsk = ask;
            futAtMs = nowMs;
            return;
        }
        VolRevEngine.OptionTerm term = terms.computeIfAbsent(instrumentId,
            id -> VolRevEngine.optionTerm(id, underlying));
        if (term == null) return;
        double forward = futBid > 0 && futAsk > 0 ? 0.5 * (futBid + futAsk) : Double.NaN;
        if (!Double.isFinite(forward)) return;
        book.put(instrumentId, new Book(bid > 0 ? bid : Double.NaN, ask > 0 ? ask : Double.NaN, forward));
    }

    /**
     * Runs the minutes due at {@code nowMs}, the skipped ones included (up to
     * {@link #CATCH_UP_MAX}), and returns the newest view, or null when no
     * minute with data was due.
     */
    SurfaceCenter.View runDue(long nowMs) {
        long grid = Math.floorDiv(nowMs, FRAME_MS) * FRAME_MS;
        if (grid <= frameAt) return null;
        long from = frameAt == Long.MIN_VALUE ? grid
            : Math.max(frameAt + FRAME_MS, grid - (CATCH_UP_MAX - 1) * FRAME_MS);
        frameAt = grid;
        List<long[]> minutes = new ArrayList<>();
        LocalDate latestDay = null;
        for (long minute = from; minute <= grid; minute += FRAME_MS) {
            LocalDateTime local = VolRevEngine.local(minute);
            if (!track.inSession(local)) continue;
            LocalDate day = clock.tradingDayOf(local);
            if (day == null || clock.ordinal(day) < 0 || !(tau(day) > 0)) continue;
            minutes.add(new long[] {minute});
            latestDay = day;
        }
        if (minutes.isEmpty()) return null;
        List<SmilePoint> points;
        double forward;
        synchronized (this) {
            points = points(latestDay, grid);
            forward = futBid > 0 && futAsk > 0 ? 0.5 * (futBid + futAsk) : Double.NaN;
        }
        SurfaceCenter.View view = null;
        for (long[] minute : minutes) {
            LocalDateTime local = VolRevEngine.local(minute[0]);
            LocalDate day = clock.tradingDayOf(local);
            // the book holds today's quotes only: a skipped minute of another day has no data
            List<SmilePoint> framePoints = day.equals(latestDay) ? points : null;
            CenterTrack.Outcome outcome = track.frame(local, minute[0], day, clock.ordinal(day), tau(day),
                forward, framePoints);
            if (outcome.view() != null) view = outcome.view();
        }
        long block = Math.floorDiv(grid, SAVE_MS);
        if (block != savedBlock) {
            savedBlock = block;
            store.save(underlying, track.state());
        }
        return view;
    }

    void save() {
        store.save(underlying, track.state());
    }

    /** The frame's points, null when there is no data: no fresh futures mid or no option quote. */
    private List<SmilePoint> points(LocalDate day, long gridMs) {
        if (day == null || !day.equals(bookDay) || book.isEmpty()) return null;
        if (!(futBid > 0 && futAsk > 0) || gridMs - futAtMs > VolRevEngine.FORWARD_MAX_AGE_MS) return null;
        double forward = 0.5 * (futBid + futAsk);
        List<SmilePoints.RawQuote> quotes = new ArrayList<>(book.size());
        for (Map.Entry<String, Book> entry : book.entrySet()) {
            VolRevEngine.OptionTerm term = terms.get(entry.getKey());
            Book quote = entry.getValue();
            quotes.add(new SmilePoints.RawQuote(term.call(), term.strike(), quote.bid(), quote.ask(), quote.forward()));
        }
        return SmilePoints.build(quotes, tau(day), forward, FitConfig.DEFAULT);
    }

    private double tau(LocalDate day) {
        long days = ChronoUnit.DAYS.between(day, expiry) + 1;
        return days <= 0 ? 0 : days / 365.0;
    }
}
