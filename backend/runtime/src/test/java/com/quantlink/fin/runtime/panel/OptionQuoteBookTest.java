package com.quantlink.fin.runtime.panel;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionQuoteBookTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 8);
    private static final int TRADING_DAY = 20261208;

    private OptionQuote quote(double bid, int bidQty, double ask, int askQty, long eventMs) {
        return new OptionQuote(bid, bidQty, ask, askQty, 0, 0, 0, 0, 0, eventMs, TRADING_DAY, 0);
    }

    @Test
    void firstStateOfAContractIsNew() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        assertEquals(OptionQuoteBook.Change.NEW, result.change());
        assertTrue(result.pricesMoved());
        assertNull(result.before());
        assertEquals(800, result.after().bid());
    }

    @Test
    void movedPricesAreReportedAsPriceChange() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(801, 2, 805, 3, 2_000));
        assertEquals(OptionQuoteBook.Change.PRICE, result.change());
        assertTrue(result.pricesMoved());
    }

    @Test
    void quantityOnlyChangeIsNotAPriceChange() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(800, 7, 805, 1, 2_000));
        assertEquals(OptionQuoteBook.Change.STATE, result.change());
        assertFalse(result.pricesMoved());
        // the quantities are still the latest ones
        assertEquals(7, book.quote("ag2702C11000").bidQty());
        assertEquals(1, book.quote("ag2702C11000").askQty());
    }

    @Test
    void identicalPricesOnBothSidesAreRequiredForNoPriceChange() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        // only the ask moves
        assertEquals(OptionQuoteBook.Change.PRICE,
            book.apply("ag2702C11000", quote(800, 2, 806, 3, 2_000)).change());
    }

    @Test
    void aSideDisappearingIsAPriceChange() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(800, 2, 0, 0, 2_000));
        assertEquals(OptionQuoteBook.Change.PRICE, result.change());
        assertFalse(book.quote("ag2702C11000").hasAsk());
        assertTrue(book.quote("ag2702C11000").hasBid());
    }

    @Test
    void aSideThatLosesItsLastLotIsAPriceChangeEvenAtTheSamePrice() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        // some feeds keep the price of an emptied level
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(800, 0, 805, 3, 2_000));
        assertEquals(OptionQuoteBook.Change.PRICE, result.change());
        assertFalse(book.quote("ag2702C11000").hasBid());
    }

    @Test
    void aStateFromAnEarlierDayIsKeptWithItsOwnDay() {
        // A thinly traded contract can sit a day behind its futures: GFEX options
        // did. Its book is still the last known one, so it is kept, dated.
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        OptionQuote yesterday = new OptionQuote(800, 2, 805, 3, 0, 0, 0, 0, 0,
            1_000, 20261207, 0);
        OptionQuoteBook.Result result = book.apply("ag2702C11000", yesterday);
        assertEquals(OptionQuoteBook.Change.NEW, result.change());
        assertEquals(20261207, book.quote("ag2702C11000").tradingDay());
        // the book itself still stands for its own trading day
        assertEquals(DAY, book.tradingDay());
    }

    @Test
    void aStateFromALaterDayRollsTheBookRatherThanBeingApplied() {
        // the roll is the caller's decision: it opens a new book for the new day
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        OptionQuote tomorrow = new OptionQuote(800, 2, 805, 3, 0, 0, 0, 0, 0,
            1_000, 20261209, 0);
        OptionQuoteBook.Result result = book.apply("ag2702C11000", tomorrow);
        assertEquals(OptionQuoteBook.Change.OTHER_DAY, result.change());
        assertNull(book.quote("ag2702C11000"));
    }

    @Test
    void anEarlierStateCannotMoveTheBookBackwards() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 2_000));
        OptionQuoteBook.Result result = book.apply("ag2702C11000", quote(790, 2, 795, 3, 1_000));
        assertEquals(OptionQuoteBook.Change.STALE, result.change());
        assertEquals(800, book.quote("ag2702C11000").bid());
    }

    @Test
    void theUnderlyingIsKeptApartFromTheOptions() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702", quote(10937, 6, 10938, 1, 1_000));
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        assertEquals(10937.5, book.underlying().mid());
        assertEquals(1, book.options().size());
        assertEquals("ag2702C11000", book.options().get(0).instrumentId());
    }

    @Test
    void sequenceCountsTheStatesOfEachContract() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3, 1_000));
        book.apply("ag2702C11000", quote(800, 4, 805, 3, 2_000));
        assertEquals(2, book.quote("ag2702C11000").sequence());
    }
}
