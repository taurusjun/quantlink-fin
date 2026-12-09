package com.quantlink.fin.runtime.panel;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Last quoted state of every contract of one product month.
 *
 * <p>This is a plain cache: it applies what the feed sends and never decides
 * whether a quote is good enough to price with. Two things are recorded for the
 * caller: which contracts changed their quoted prices, and whether any contract
 * of the chain crossed into another trading day.</p>
 *
 * <p>Not thread-safe; the valuation thread owns it.</p>
 */
public final class OptionQuoteBook {
    /** What applying one tick to a contract told the caller. */
    public enum Change {
        /** First state ever seen for the contract. */
        NEW,
        /** Bid or ask price differs from the previous state. */
        PRICE,
        /** Prices unchanged; quantity, volume or another field moved. */
        STATE,
        /** The tick is from another trading day than the book's; nothing was applied. */
        OTHER_DAY,
        /** The tick is not newer than the stored state; nothing was applied. */
        STALE
    }

    public record Result(Change change, OptionQuote before, OptionQuote after) {
        public boolean pricesMoved() {
            return change == Change.NEW || change == Change.PRICE;
        }
    }

    /** One contract of the chain and what is known about it. */
    public record Entry(String instrumentId, OptionQuote quote, boolean underlying) { }

    private final String underlyingId;
    private final LocalDate tradingDay;
    private final Map<String, OptionQuote> quotes = new LinkedHashMap<>();
    private final Map<String, Long> sequences = new LinkedHashMap<>();

    private OptionQuoteBook(String underlyingId, LocalDate tradingDay) {
        this.underlyingId = underlyingId;
        this.tradingDay = tradingDay;
    }

    /** An empty book for the given underlying whose trading day is {@code tradingDay}. */
    public static OptionQuoteBook empty(String underlyingId, LocalDate tradingDay) {
        return new OptionQuoteBook(underlyingId, tradingDay);
    }

    public String underlyingId() {
        return underlyingId;
    }

    public LocalDate tradingDay() {
        return tradingDay;
    }

    public OptionQuote underlying() {
        return quotes.get(underlyingId);
    }

    public OptionQuote quote(String instrumentId) {
        return quotes.get(instrumentId);
    }

    public boolean contains(String instrumentId) {
        return quotes.containsKey(instrumentId);
    }

    public int size() {
        return quotes.size();
    }

    /** Entries in insertion order; the underlying is not included. */
    public List<Entry> options() {
        List<Entry> out = new ArrayList<>(quotes.size());
        for (Map.Entry<String, OptionQuote> entry : quotes.entrySet()) {
            if (!entry.getKey().equals(underlyingId)) {
                out.add(new Entry(entry.getKey(), entry.getValue(), false));
            }
        }
        return out;
    }

    /**
     * Applies a quoted state to a contract.
     *
     * <p>A state newer than the book's trading day is refused here: that is the
     * roll to a new session, and the caller opens a new book for it. A state
     * from an <em>earlier</em> day is accepted, because a contract that barely
     * trades can sit a day behind while its futures have already rolled — GFEX
     * options did exactly that. Each stored quote keeps its own trading day, so
     * the panel shows how old it is instead of hiding it.</p>
     *
     * <p>A state that is not newer than the stored one (same or earlier exchange
     * time) is refused, so an out-of-order delivery cannot move the book
     * backwards.</p>
     */
    public Result apply(String instrumentId, OptionQuote next) {
        Objects.requireNonNull(instrumentId, "instrumentId");
        Objects.requireNonNull(next, "quote");
        if (next.tradingDay() > OptionQuote.toDay(tradingDay)) {
            return new Result(Change.OTHER_DAY, quotes.get(instrumentId), null);
        }
        OptionQuote previous = quotes.get(instrumentId);
        if (previous != null && next.eventTimeMs() < previous.eventTimeMs()) {
            return new Result(Change.STALE, previous, null);
        }
        long sequence = sequences.getOrDefault(instrumentId, 0L) + 1;
        OptionQuote stored = new OptionQuote(next.bid(), next.bidQty(), next.ask(), next.askQty(),
            next.lastPrice(), next.volume(), next.openInterest(), next.upperLimit(), next.lowerLimit(),
            next.eventTimeMs(), next.tradingDay(), sequence);
        quotes.put(instrumentId, stored);
        sequences.put(instrumentId, sequence);
        Change change = previous == null ? Change.NEW
            : previous.samePrices(next) ? Change.STATE : Change.PRICE;
        return new Result(change, previous, stored);
    }

}
