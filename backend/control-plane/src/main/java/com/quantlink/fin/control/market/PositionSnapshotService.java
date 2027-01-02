package com.quantlink.fin.control.market;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.PositionSnapshotMapper;
import com.quantlink.fin.control.mapper.SettlementPriceMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** One transaction for the complete CTP position snapshot replacement. */
@Service
public class PositionSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(PositionSnapshotService.class);

    public record Row(String instrumentId, int longQty, int shortQty, int todayLong,
                      int todayShort, int yesterdayLong, int yesterdayShort, double avgPrice,
                      double longAvgPrice, double shortAvgPrice, double settlementPrice,
                      long timestamp) {
    }

    private final PositionSnapshotMapper mapper;
    private final SettlementPriceMapper settlementPrices;
    private final TradingCalendarService calendar;

    public PositionSnapshotService(PositionSnapshotMapper mapper,
                                   SettlementPriceMapper settlementPrices,
                                   TradingCalendarService calendar) {
        this.mapper = mapper;
        this.settlementPrices = settlementPrices;
        this.calendar = calendar;
    }

    @Transactional
    public void replace(String accountId, List<Row> rows, long snapshotTimestampNanos) {
        if (snapshotTimestampNanos > 0) {
            java.time.Instant latestTrade = mapper.latestTradeAt(accountId);
            java.time.Instant snapshot = java.time.Instant.ofEpochSecond(
                snapshotTimestampNanos / 1_000_000_000L,
                snapshotTimestampNanos % 1_000_000_000L);
            if (latestTrade != null && snapshot.isBefore(latestTrade)) {
                log.warn("[position-snapshot] ignoring snapshot older than fill account={} snapshot={} trade={}", accountId, snapshot, latestTrade, QuantLinkLog.event("fin.control.account.position_snapshot_service"));
                return;
            }
        }
        mapper.insertHistory(accountId);
        if (rows.isEmpty()) {
            mapper.deletePositions(accountId);
        } else {
            mapper.deletePositionsMissing(accountId,
                rows.stream().map(Row::instrumentId).toList());
        }
        for (Row row : rows) {
            Double multiplier = mapper.findMultiplier(row.instrumentId());
            double m = multiplier == null || multiplier <= 0 ? 1 : multiplier;
            double avg = row.avgPrice() / m;
            double longAvg = row.longAvgPrice() > 0 ? row.longAvgPrice() / m : avg;
            double shortAvg = row.shortAvgPrice() > 0 ? row.shortAvgPrice() / m : avg;
            mapper.upsertPosition(accountId, row.instrumentId(), row.longQty(), row.shortQty(),
                row.todayLong(), row.todayShort(), row.yesterdayLong(), row.yesterdayShort(),
                avg, longAvg, shortAvg);
            if (row.settlementPrice() > 0) {
                settlementPrices.upsert(row.instrumentId(),
                    calendar.tradingDayForNow().toString(), row.settlementPrice(), "CTP");
            }
        }
    }
}
