package com.quantlink.fin.runtime.panel;

import java.time.LocalDate;

/**
 * Best bid / best ask of one contract as the panel shows it.
 *
 * <p>The panel only reports what the market quotes. It keeps the last state of
 * each contract, remembers when that state was produced, and tells the caller
 * whether a new tick moved the quoted prices. Whether a quote takes part in a
 * curve fit is decided elsewhere.</p>
 *
 * @param bid            best bid price, 0 when there is no bid
 * @param bidQty         lots at the best bid, 0 when there is no bid
 * @param ask            best ask price, 0 when there is no ask
 * @param askQty         lots at the best ask, 0 when there is no ask
 * @param lastPrice      last traded price, 0 when none
 * @param volume         cumulative volume of the trading day
 * @param openInterest   open interest
 * @param upperLimit     upper limit price, 0 when the feed does not carry it
 * @param lowerLimit     lower limit price, 0 when the feed does not carry it
 * @param eventTimeMs    exchange time of this state (ActionDay + UpdateTime)
 * @param tradingDay     trading day the state belongs to, yyyymmdd
 * @param sequence       number of states applied to this contract so far
 */
public record OptionQuote(double bid, int bidQty, double ask, int askQty,
                          double lastPrice, long volume, double openInterest,
                          double upperLimit, double lowerLimit,
                          long eventTimeMs, int tradingDay, long sequence) {

    public static OptionQuote empty() {
        return new OptionQuote(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    public boolean hasBid() {
        return bid > 0 && bidQty > 0;
    }

    public boolean hasAsk() {
        return ask > 0 && askQty > 0;
    }

    /** Forward mid of a two-sided futures quote; NaN when there is no two-sided quote. */
    public double mid() {
        return hasBid() && hasAsk() ? (bid + ask) / 2 : Double.NaN;
    }

    /**
     * True when this state quotes the same bid and ask prices as {@code other}.
     * A side with no lots is not a quoted price, so a side appearing or
     * disappearing counts as a change even when its price field is unchanged.
     */
    public boolean samePrices(OptionQuote other) {
        return other != null && bid == other.bid && ask == other.ask
            && hasBid() == other.hasBid() && hasAsk() == other.hasAsk();
    }

    /** True when both states quote the same best bid and best ask, lots included. */
    public boolean sameBook(OptionQuote other) {
        return samePrices(other) && bidQty == other.bidQty && askQty == other.askQty;
    }

    /** True when the state belongs to a trading day other than {@code today}. */
    public boolean isOtherTradingDay(LocalDate today) {
        return tradingDay != toDay(today);
    }

    public static int toDay(LocalDate date) {
        return date.getYear() * 10_000 + date.getMonthValue() * 100 + date.getDayOfMonth();
    }
}
