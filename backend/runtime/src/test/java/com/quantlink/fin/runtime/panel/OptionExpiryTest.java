package com.quantlink.fin.runtime.panel;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionExpiryTest {
    /** Trading days of January 2027: New Year's Day and the weekends are closed. */
    private static final List<LocalDate> JANUARY_2027 = List.of(
        LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 6),
        LocalDate.of(2027, 1, 7), LocalDate.of(2027, 1, 8),
        LocalDate.of(2027, 1, 11), LocalDate.of(2027, 1, 12), LocalDate.of(2027, 1, 13),
        LocalDate.of(2027, 1, 14), LocalDate.of(2027, 1, 15),
        LocalDate.of(2027, 1, 18), LocalDate.of(2027, 1, 19), LocalDate.of(2027, 1, 20),
        LocalDate.of(2027, 1, 21), LocalDate.of(2027, 1, 22),
        LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 26), LocalDate.of(2027, 1, 27),
        LocalDate.of(2027, 1, 28), LocalDate.of(2027, 1, 29));

    @Test
    void theDeliveryMonthIsReadFromTheFuturesCode() {
        assertEquals(YearMonth.of(2027, 2), OptionExpiry.deliveryMonth("ag2702"));
        assertEquals(YearMonth.of(2026, 12), OptionExpiry.deliveryMonth("au2612"));
        assertThrows(IllegalArgumentException.class, () -> OptionExpiry.deliveryMonth("ag2702C11000"));
    }

    @Test
    void shfeOptionsExpireOnTheFifthToLastTradingDayOfTheMonthBeforeDelivery() {
        // January 2027 ends on Friday the 29th: 29, 28, 27, 26 are the last four trading days
        assertEquals(LocalDate.of(2027, 1, 25), OptionExpiry.shfe(YearMonth.of(2027, 2), JANUARY_2027));
    }

    @Test
    void daysOfOtherMonthsAreIgnored() {
        List<LocalDate> withNeighbours = java.util.stream.Stream.concat(
            java.util.stream.Stream.of(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 2, 1)),
            JANUARY_2027.stream()).toList();
        assertEquals(LocalDate.of(2027, 1, 25),
            OptionExpiry.shfe(YearMonth.of(2027, 2), withNeighbours));
    }

    @Test
    void aMonthWithoutFiveTradingDaysIsRejectedNotGuessed() {
        assertThrows(IllegalArgumentException.class,
            () -> OptionExpiry.shfe(YearMonth.of(2027, 2), JANUARY_2027.subList(0, 4)));
    }
}
