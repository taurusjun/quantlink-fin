package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.telemetry.TelemetryEvent;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Periodically writes account/position snapshots to the async telemetry sink. */
@Component
public class TelemetrySnapshotScheduler {
    private final ApiMapper mapper;
    private final TelemetryService telemetry;

    public TelemetrySnapshotScheduler(ApiMapper mapper, TelemetryService telemetry) {
        this.mapper = mapper;
        this.telemetry = telemetry;
    }

    @Scheduled(fixedDelayString = "${qf.telemetry.snapshot-ms:30000}",
        initialDelayString = "${qf.telemetry.snapshot-ms:30000}")
    public void snapshot() {
        List<Map<String, Object>> accounts = mapper.listAccounts();
        for (Map<String, Object> row : accounts) {
            telemetry.write(new TelemetryEvent.AccountSnapshot(Instant.now(),
                String.valueOf(row.get("id")),
                number(row.get("balance")),
                number(row.get("available")),
                number(row.get("margin")),
                0));
        }
        List<Map<String, Object>> positions = mapper.listPositions();
        for (Map<String, Object> row : positions) {
            telemetry.write(new TelemetryEvent.PositionSnapshot(Instant.now(),
                String.valueOf(row.get("account_id")),
                String.valueOf(row.get("instrument_id")),
                integer(row.get("long_qty")),
                integer(row.get("short_qty")),
                number(row.get("avg_price"))));
        }
    }

    private static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }

    private static int integer(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
