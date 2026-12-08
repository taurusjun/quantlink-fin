package com.quantlink.fin.runtime.panel;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionPanelModelTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 8);
    private static final long EVENT = 1_000_000L;
    private static final double FORWARD = 10937.5;

    private final OptionPanelModel model = new OptionPanelModel(0.02);

    private Map<String, OptionPanelModel.Terms> terms() {
        Map<String, OptionPanelModel.Terms> out = new LinkedHashMap<>();
        out.put("ag2702C11000", new OptionPanelModel.Terms("ag2702C11000", true, 11000));
        out.put("ag2702P11000", new OptionPanelModel.Terms("ag2702P11000", false, 11000));
        out.put("ag2702C13000", new OptionPanelModel.Terms("ag2702C13000", true, 13000));
        return out;
    }

    private OptionQuote quote(double bid, int bidQty, double ask, int askQty) {
        return new OptionQuote(bid, bidQty, ask, askQty, 0, 0, 0, 0, 0, EVENT, 20261208, 0);
    }

    private OptionPanelModel.Terms call(String instrumentId, double strike) {
        return new OptionPanelModel.Terms(instrumentId, true, strike);
    }

    @Test
    void bidAndAskAreSolvedSeparatelyWithTheForwardMid() {
        OptionPanelModel.Row row = model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3),
            FORWARD, 0.135);
        // the ask is worth more than the bid, so its implied vol is higher
        assertTrue(row.bidVol() > 0);
        assertTrue(row.askVol() > row.bidVol());
        assertTrue(row.midVol() > row.bidVol() && row.midVol() < row.askVol());
    }

    @Test
    void oneOptionIsValuedOnItsOwn() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702C11000", quote(800, 2, 805, 3));
        book.apply("ag2702P11000", quote(10, 1, 12, 1));
        OptionPanelModel.Row row = model.value(call("ag2702C11000", 11000),
            book.quote("ag2702C11000"), FORWARD, 0.135);
        OptionPanelModel.Row same = model.value(book, terms(), FORWARD, 0.135).get(0);
        assertEquals(same, row);
    }

    @Test
    void theWholeChainIsValuedInBookOrder() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702", quote(10937, 6, 10938, 1));
        book.apply("ag2702P11000", quote(10, 1, 12, 1));
        book.apply("ag2702C11000", quote(800, 2, 805, 3));
        List<OptionPanelModel.Row> rows = model.value(book, terms(), FORWARD, 0.135);
        assertEquals(List.of("ag2702P11000", "ag2702C11000"),
            rows.stream().map(OptionPanelModel.Row::instrumentId).toList());
        assertFalse(rows.get(0).call());
        assertTrue(rows.get(1).call());
    }

    @Test
    void aMissingSideHasNoVol() {
        OptionPanelModel.Row row = model.value(call("ag2702C11000", 11000), quote(800, 2, 0, 0),
            FORWARD, 0.135);
        assertTrue(row.bidVol() != null);
        assertNull(row.askVol());
        assertNull(row.midVol());
    }

    @Test
    void aPremiumOutsideTheArbitrageBoundsHasNoVol() {
        // a call at 13000 bid above the forward is worth more than the forward: impossible
        OptionPanelModel.Row row = model.value(call("ag2702C13000", 13000), quote(10940, 2, 10950, 3),
            FORWARD, 0.135);
        assertNull(row.bidVol());
        assertNull(row.askVol());
    }

    @Test
    void withoutATwoSidedForwardNoVolIsSolved() {
        OptionPanelModel.Row row = model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3),
            Double.NaN, 0.135);
        assertEquals(800, row.bid());
        assertNull(row.bidVol());
        assertNull(row.askVol());
    }

    @Test
    void withoutTimeLeftNoVolIsSolved() {
        assertNull(model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3), FORWARD, 0).bidVol());
    }

    @Test
    void aContractWithoutTermsIsSkipped() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702", quote(10937, 6, 10938, 1));
        book.apply("ag2702C11000", quote(800, 2, 805, 3));
        book.apply("ag2702P11100", quote(10, 1, 12, 1));
        List<OptionPanelModel.Row> rows = model.value(book, terms(), FORWARD, 0.135);
        assertEquals(1, rows.size());
        assertEquals("ag2702C11000", rows.get(0).instrumentId());
    }

    @Test
    void quotesAreNeverFiltered() {
        OptionQuoteBook book = OptionQuoteBook.empty("ag2702", DAY);
        book.apply("ag2702", quote(10937, 6, 10938, 1));
        book.apply("ag2702C11000", quote(900, 2, 800, 3));      // crossed
        book.apply("ag2702P11000", quote(1, 1, 2000, 1));       // absurdly wide
        book.apply("ag2702C13000", quote(1, 1, 1, 1));          // deep out of the money
        List<OptionPanelModel.Row> rows = model.value(book, terms(), FORWARD, 0.135);
        assertEquals(3, rows.size());
        assertEquals(900, rows.get(0).bid());
        assertEquals(800, rows.get(0).ask());
        assertTrue(rows.get(0).crossed());
        assertEquals(1, rows.get(1).bid());
        assertEquals(2000, rows.get(1).ask());
        assertFalse(rows.get(1).crossed());
    }

    @Test
    void theStateKeepsItsExchangeTimeAndTheTradedFields() {
        OptionQuote state = new OptionQuote(835, 2, 862.5, 2, 850, 7712, 2522, 3025, 0.5,
            EVENT + 7, 20261208, 3);
        OptionPanelModel.Row row = model.value(call("ag2702C11000", 11000), state, FORWARD, 0.135);
        assertEquals(EVENT + 7, row.eventTimeMs());
        assertEquals(850, row.lastPrice());
        assertEquals(7712, row.volume());
        assertEquals(2522, row.openInterest());
        assertEquals(3025, row.upperLimit());
        assertEquals(0.5, row.lowerLimit());
    }

    @Test
    void theSameStateSolvesToTheSameVols() {
        OptionPanelModel.Row first = model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3),
            FORWARD, 0.135);
        OptionPanelModel.Row second = model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3),
            FORWARD, 0.135);
        assertEquals(first, second);
    }

    @Test
    void aNewerStateWithTheSamePricesKeepsTheSolvedVols() {
        OptionPanelModel.Row valued = model.value(call("ag2702C11000", 11000), quote(800, 2, 805, 3),
            FORWARD, 0.135);
        OptionQuote later = new OptionQuote(800, 9, 805, 1, 803, 7713, 2522, 3025, 0.5,
            EVENT + 900, 20261208, 2);
        OptionPanelModel.Row row = OptionPanelModel.withState(valued, later);
        assertEquals(valued.bidVol(), row.bidVol());
        assertEquals(valued.askVol(), row.askVol());
        assertEquals(valued.midVol(), row.midVol());
        assertEquals(9, row.bidQty());
        assertEquals(1, row.askQty());
        assertEquals(803, row.lastPrice());
        assertEquals(7713, row.volume());
        assertEquals(EVENT + 900, row.eventTimeMs());
    }
}
