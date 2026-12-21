package com.quantlink.fin.runtime.quote;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuoteContractsTest {
    @Test
    void aChainIsItsFuturesAndTheOptionsOfThatMonthInEverySpelling() {
        assertTrue(QuoteContracts.belongs("ag2702", "ag2702"));
        assertTrue(QuoteContracts.belongs("ag2702C11000", "ag2702"));
        assertTrue(QuoteContracts.belongs("ag2702P9800", "ag2702"));
        assertTrue(QuoteContracts.belongs("i2511-C-620", "i2511"));
        // another month, a longer code of the same prefix, or another product
        assertFalse(QuoteContracts.belongs("ag2706C11000", "ag2702"));
        assertFalse(QuoteContracts.belongs("ag27021", "ag2702"));
        assertFalse(QuoteContracts.belongs("ag2702C", "ag2702"));
        assertFalse(QuoteContracts.belongs("au2702C900", "ag2702"));
    }

    @Test
    void anOptionIdNamesItsChainSideAndStrike() {
        QuoteContracts.Option call = QuoteContracts.option("ag2702C11000");
        assertEquals("ag2702", call.underlying());
        assertTrue(call.call());
        assertEquals(11_000, call.strike());
        QuoteContracts.Option put = QuoteContracts.option("i2511-p-620.5");
        assertEquals("i2511", put.underlying());
        assertFalse(put.call());
        assertEquals(620.5, put.strike());
        assertNull(QuoteContracts.option("ag2702"));
        assertNull(QuoteContracts.option("ag2702X11000"));
    }
}
