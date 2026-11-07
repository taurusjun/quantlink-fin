package com.quantlink.fin.runner;

import com.quantlink.fin.runtime.order.Side;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class PairSpreadRunnerTest {

    @Test
    void alignsSellHalfTickDownToValidFuturesTick() {
        assertEquals(11866.0, PairSpreadRunner.alignPrice(11866.5, Side.SELL, 1.0));
    }

    @Test
    void alignsBuyHalfTickUpToValidFuturesTick() {
        assertEquals(11867.0, PairSpreadRunner.alignPrice(11866.5, Side.BUY, 1.0));
    }

    @Test
    void keepsValidTickUnchanged() {
        assertEquals(11869.0, PairSpreadRunner.alignPrice(11869.0, Side.BUY, 1.0));
        assertEquals(11866.0, PairSpreadRunner.alignPrice(11866.0, Side.SELL, 1.0));
    }

    @Test
    void singleLegPositionIsNotAPairPosition() {
        assertEquals(0, PairSpreadRunner.pairPosition(1, 0));
        assertEquals(0, PairSpreadRunner.pairPosition(-1, 0));
        assertEquals(0, PairSpreadRunner.pairPosition(0, 1));
        assertEquals(0, PairSpreadRunner.pairPosition(0, -1));
    }

    @Test
    void matchedLegsProducePairPosition() {
        assertEquals(1, PairSpreadRunner.pairPosition(1, -1));
        assertEquals(-1, PairSpreadRunner.pairPosition(-1, 1));
        assertEquals(1, PairSpreadRunner.pairPosition(2, -1));
        assertEquals(-1, PairSpreadRunner.pairPosition(-2, 1));
    }

    @Test
    void supportsHalfTickInstruments() {
        assertEquals(0.5, PairSpreadRunner.alignPrice(0.25, Side.BUY, 0.5));
        assertEquals(0.5, PairSpreadRunner.alignPrice(0.75, Side.SELL, 0.5));
    }

    @Test
    void daySessionIsActiveOnlyInsideWindow() {
        PairSpreadRunner.TradingSession day = new PairSpreadRunner.TradingSession(
            "DAY", LocalTime.of(9, 0), LocalTime.of(15, 0));
        assertNotNull(PairSpreadRunner.firstActive(List.of(day), LocalTime.of(10, 0)));
        assertNull(PairSpreadRunner.firstActive(List.of(day), LocalTime.of(20, 0)));
    }

    @Test
    void nightSessionWrapsPastMidnight() {
        PairSpreadRunner.TradingSession night = new PairSpreadRunner.TradingSession(
            "NIGHT", LocalTime.of(21, 0), LocalTime.of(2, 30));
        assertNotNull(PairSpreadRunner.firstActive(List.of(night), LocalTime.of(21, 0)));
        assertNotNull(PairSpreadRunner.firstActive(List.of(night), LocalTime.of(1, 0)));
        assertNotNull(PairSpreadRunner.firstActive(List.of(night), LocalTime.of(2, 30)));
        assertNull(PairSpreadRunner.firstActive(List.of(night), LocalTime.of(12, 0)));
    }

    @Test
    void nightSessionStartDateMovesBackBeforeEnd() {
        PairSpreadRunner.TradingSession night = new PairSpreadRunner.TradingSession(
            "NIGHT", LocalTime.of(21, 0), LocalTime.of(2, 30));
        LocalDate today = LocalDate.of(2026, 11, 8);
        assertEquals(LocalDate.of(2026, 11, 7),
            PairSpreadRunner.sessionStartDate(night, LocalTime.of(1, 0), today));
        assertEquals(today, PairSpreadRunner.sessionStartDate(night, LocalTime.of(21, 0), today));
    }
}
