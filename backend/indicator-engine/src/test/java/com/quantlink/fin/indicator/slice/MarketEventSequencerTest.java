package com.quantlink.fin.indicator.slice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MarketEventSequencerTest {
    private static MarketEvent event(String instrument, int session, long seq) {
        return new MarketEvent("SIMNOW", "SHFE", instrument, session, seq,
            seq * 100L, 100, 1_700_000_000_000L + seq, 100 + seq);
    }

    @Test
    void scopesSequenceByInstrumentAndSession() {
        MarketEventSequencer sequencer = new MarketEventSequencer(2);
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("au2612", 7, 1)));
        assertEquals(MarketEventSequencer.Decision.DUPLICATE_OR_STALE,
            sequencer.observe(event("au2612", 7, 1)));
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("ag2612", 7, 1)));
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("au2612", 8, 1)));
        assertEquals(1, sequencer.lastSeq("SIMNOW", "au2612", 8));
    }

    @Test
    void acceptsSequenceResetWhenEventTimeAdvances() {
        MarketEventSequencer sequencer = new MarketEventSequencer(2);
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("au2612", 7, 100)));
        assertEquals(MarketEventSequencer.Decision.ACCEPT,
            sequencer.observe(new MarketEvent("SIMNOW", "SHFE", "au2612", 7, 1,
                0, 100, 1_700_000_000_500L, 101)));
        assertEquals(MarketEventSequencer.Decision.DUPLICATE_OR_STALE,
            sequencer.observe(new MarketEvent("SIMNOW", "SHFE", "au2612", 7, 1,
                0, 100, 1_700_000_000_000L, 99)));
    }

    @Test
    void acceptsNewAeronSessionEvenIfSessionNumberIsLower() {
        MarketEventSequencer sequencer = new MarketEventSequencer(2);
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("au2612", 8, 1)));
        assertEquals(MarketEventSequencer.Decision.ACCEPT,
            sequencer.observe(event("au2612", 7, 2)));
        assertEquals(MarketEventSequencer.Decision.DUPLICATE_OR_STALE,
            sequencer.observe(event("au2612", 7, 2)));
    }

    @Test
    void gapWithinBudgetIsAcceptedAndBeyondBudgetIsFlagged() {
        MarketEventSequencer sequencer = new MarketEventSequencer(2);
        sequencer.observe(event("au2612", 7, 1));
        assertEquals(MarketEventSequencer.Decision.ACCEPT, sequencer.observe(event("au2612", 7, 4)));
        assertEquals(MarketEventSequencer.Decision.GAP, sequencer.observe(event("au2612", 7, 8)));
    }
}
