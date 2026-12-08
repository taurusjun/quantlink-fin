package com.quantlink.fin.runtime.panel;

import com.quantlink.fin.runtime.option.OptionPricing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns the quoted state of a chain into what the panel shows: the implied
 * volatility of every best bid and best ask, solved with the current forward.
 *
 * <p>Nothing is filtered here. A quote without a bid has no bid vol, a quote
 * outside the no-arbitrage bounds has no vol, and both are reported as they
 * are. Deciding which quotes take part in a curve is the job of the fitting
 * module that consumes this output.</p>
 */
public final class OptionPanelModel {
    /** Vol bounds the solver searches in. */
    public static final double MIN_VOL = 0.011;
    public static final double MAX_VOL = 5.0;

    /** Contract terms needed to price an option. */
    public record Terms(String instrumentId, boolean call, double strike) {
    }

    /**
     * Quoted state of one option together with the implied vols of its best bid
     * and best ask.
     *
     * @param crossed true when the bid is at or above the ask; reported, never hidden
     */
    public record Row(String instrumentId, boolean call, double strike,
                      double bid, int bidQty, double ask, int askQty,
                      Double bidVol, Double askVol, Double midVol, boolean crossed,
                      long eventTimeMs, double lastPrice, long volume, double openInterest,
                      double upperLimit, double lowerLimit) {
    }

    private final double rate;

    public OptionPanelModel(double rate) {
        this.rate = rate;
    }

    /**
     * Values every option of the book that has terms, in book order.
     *
     * @param forward  futures mid to solve against, NaN when there is no two-sided futures quote
     * @param years    years to expiry
     */
    public List<Row> value(OptionQuoteBook book, Map<String, Terms> terms,
                           double forward, double years) {
        List<Row> rows = new ArrayList<>(book.size());
        for (OptionQuoteBook.Entry entry : book.options()) {
            Terms term = terms.get(entry.instrumentId());
            if (term == null) continue;
            rows.add(value(term, entry.quote(), forward, years));
        }
        return List.copyOf(rows);
    }

    /** Values one option against one forward; this is the only place a vol is solved. */
    public Row value(Terms term, OptionQuote quote, double forward, double years) {
        Double bidVol = quote.hasBid() ? vol(quote.bid(), forward, term, years) : null;
        Double askVol = quote.hasAsk() ? vol(quote.ask(), forward, term, years) : null;
        Double midVol = bidVol != null && askVol != null
            ? vol((quote.bid() + quote.ask()) / 2, forward, term, years) : null;
        return new Row(term.instrumentId(), term.call(), term.strike(),
            quote.bid(), quote.bidQty(), quote.ask(), quote.askQty(),
            bidVol, askVol, midVol, crossed(quote),
            quote.eventTimeMs(), quote.lastPrice(), quote.volume(), quote.openInterest(),
            quote.upperLimit(), quote.lowerLimit());
    }

    /**
     * The same row for a newer state of the contract that quotes the same bid
     * and ask prices: the vols cannot have moved, so none is solved again.
     */
    public static Row withState(Row row, OptionQuote quote) {
        return new Row(row.instrumentId(), row.call(), row.strike(),
            quote.bid(), quote.bidQty(), quote.ask(), quote.askQty(),
            row.bidVol(), row.askVol(), row.midVol(), crossed(quote),
            quote.eventTimeMs(), quote.lastPrice(), quote.volume(), quote.openInterest(),
            quote.upperLimit(), quote.lowerLimit());
    }

    private static boolean crossed(OptionQuote quote) {
        return quote.hasBid() && quote.hasAsk() && quote.bid() >= quote.ask();
    }

    /** Implied vol of one premium, or null when no vol in [{@link #MIN_VOL}, {@link #MAX_VOL}] prices it. */
    private Double vol(double premium, double forward, Terms term, double years) {
        if (!(forward > 0) || !(years > 0) || !(premium > 0)) return null;
        double vol = OptionPricing.impliedVol(premium, forward, term.strike(), years, rate, term.call());
        if (Double.isNaN(vol) || vol < MIN_VOL || vol > MAX_VOL) return null;
        return vol;
    }
}
