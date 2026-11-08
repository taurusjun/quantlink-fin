package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.PositionSnapshotMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** One transaction for the complete CTP position snapshot replacement. */
@Service
public class PositionSnapshotService {
    public record Row(String instrumentId, int longQty, int shortQty, int todayLong,
                      int todayShort, int yesterdayLong, int yesterdayShort, double avgPrice,
                      long timestamp) {
    }

    private final PositionSnapshotMapper mapper;

    public PositionSnapshotService(PositionSnapshotMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public void replace(String accountId, List<Row> rows, long snapshotTimestampNanos) {
        if (snapshotTimestampNanos > 0) {
            java.time.Instant latestTrade = mapper.latestTradeAt(accountId);
            java.time.Instant snapshot = java.time.Instant.ofEpochSecond(
                snapshotTimestampNanos / 1_000_000_000L,
                snapshotTimestampNanos % 1_000_000_000L);
            if (latestTrade != null && snapshot.isBefore(latestTrade)) {
                System.err.println("[position-snapshot] ignoring snapshot older than fill account="
                    + accountId + " snapshot=" + snapshot + " trade=" + latestTrade);
                return;
            }
        }
        mapper.insertHistory(accountId);
        mapper.deletePositions(accountId);
        for (Row row : rows) {
            mapper.upsertPosition(accountId, row.instrumentId(), row.longQty(), row.shortQty(),
                row.todayLong(), row.todayShort(), row.yesterdayLong(), row.yesterdayShort(),
                row.avgPrice());
        }
    }
}
