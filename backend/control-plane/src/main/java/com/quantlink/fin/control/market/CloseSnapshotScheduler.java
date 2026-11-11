package com.quantlink.fin.control.market;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Schedules close snapshots after the day/night sessions. The service still
 * fails closed when the latest venue position snapshot is stale, so this task
 * does not invent a position book when the CTP query has not completed.
 */
@Component
public class CloseSnapshotScheduler {
    private static final Logger log = LoggerFactory.getLogger(CloseSnapshotScheduler.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final CloseSnapshotService snapshots;
    private final TradingCalendarService calendar;

    public CloseSnapshotScheduler(CloseSnapshotService snapshots,
                                  TradingCalendarService calendar) {
        this.snapshots = snapshots;
        this.calendar = calendar;
    }

    @Scheduled(cron = "0 5 15 * * MON-FRI", zone = "Asia/Shanghai")
    void dayClose() {
        capture("DAY");
    }

    @Scheduled(cron = "0 35 2 * * TUE-SAT", zone = "Asia/Shanghai")
    void nightClose() {
        capture("NIGHT");
    }

    private void capture(String sessionType) {
        try {
            if ("DAY".equals(sessionType) && !calendar.status().todayTradingDay()) {
                return;
            }
            LocalDate tradingDay = calendar.tradingDayForNow();
            Instant now = Instant.now();
            var result = snapshots.capture(new CloseSnapshotService.Request(
                tradingDay, sessionType, "AUTO:" + tradingDay + ":" + sessionType,
                "AUTO_CLOSE", now, now));
            log.info("[close-snapshot] session={} result={}", sessionType, result);
        } catch (RuntimeException ex) {
            log.error("[close-snapshot] session=" + sessionType + " failed", ex);
        }
    }
}
