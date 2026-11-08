package com.quantlink.fin.control.market;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TradingCalendarServiceTest {
    @TempDir
    Path temp;

    @Test
    void nightSessionBelongsToNextTradingDay() throws Exception {
        Path calendar = temp.resolve("days.txt");
        Files.writeString(calendar, "20261106\n20261109\n20261110\n");
        TradingCalendarService service = new TradingCalendarService(calendar.toString());
        service.load();

        assertEquals(LocalDate.of(2026, 11, 9),
            service.tradingDayFor(LocalDateTime.of(2026, 11, 6, 21, 30)));
        assertEquals(LocalDate.of(2026, 11, 9),
            service.tradingDayFor(LocalDateTime.of(2026, 11, 7, 0, 30)));
        assertEquals(LocalDate.of(2026, 11, 6),
            service.tradingDayFor(LocalDateTime.of(2026, 11, 6, 10, 0)));
    }

    @Test
    void missingCalendarFailsClosed() {
        TradingCalendarService service = new TradingCalendarService("");
        assertThrows(IllegalStateException.class,
            () -> service.tradingDayFor(LocalDateTime.of(2026, 11, 6, 10, 0)));
    }
}
