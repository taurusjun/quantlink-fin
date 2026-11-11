package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.CloseSnapshotMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CloseSnapshotServiceTest {
    private final CloseSnapshotMapper mapper = mock(CloseSnapshotMapper.class);
    private final CloseSnapshotService service = new CloseSnapshotService(mapper);
    private final Instant cutoff = Instant.parse("2026-11-11T07:05:00Z");

    @Test
    void capturesAccountAndStrategySnapshotsWhenAllocationsMatch() {
        stubBase();
        when(mapper.listAccountPositions()).thenReturn(List.of(position(
            "SIMVENUE-001", "", "", "ag2612", "SHFE", 0, 0, 0, 0)));
        when(mapper.listStrategyPositions()).thenReturn(List.of(position(
            "SIMVENUE-001", "PAIR-A", "", "ag2612", "SHFE", 0, 0, 0, 0)));

        Map<String, Object> result = service.capture(request());

        assertEquals("READY", result.get("status"));
        assertEquals(0, result.get("issueCount"));
        verify(mapper).insertRun(anyString(), eq(LocalDate.of(2026, 11, 11)),
            eq("DAY"), anyString(), eq("SNAPSHOTTING"), eq(cutoff), eq("TEST"));
        verify(mapper, org.mockito.Mockito.times(2)).insertSnapshot(any());
        verify(mapper).finishRun(anyString(), eq("READY"), eq(0), anyString());
    }

    @Test
    void readyRunWritesAccountBaseline() {
        stubBase();
        when(mapper.listAccountPositions()).thenReturn(List.of(position(
            "SIMVENUE-001", "", "", "ag2612", "SHFE", 0, 0, 0, 0)));
        when(mapper.listStrategyPositions()).thenReturn(List.of());
        String snapshotId = "11111111-1111-1111-1111-111111111111";
        when(mapper.listSnapshots(anyString())).thenReturn(List.of(Map.of(
            "snapshot_id", snapshotId, "scope_type", "ACCOUNT",
            "scope_id", "SIMVENUE-001")));
        when(mapper.listItems(snapshotId)).thenReturn(List.of(Map.of(
            "instrument_id", "ag2612", "exchange", "SHFE")));

        Map<String, Object> result = service.capture(request());

        assertEquals("READY", result.get("status"));
        verify(mapper).closeOpenBaselines(eq("ACCOUNT"), eq("SIMVENUE-001"), eq(cutoff));
        verify(mapper).insertBaseline(any());
    }

    @Test
    void recordsUnassignedAndMismatchWhenAccountHasExtraPosition() {
        stubBase();
        when(mapper.listAccountPositions()).thenReturn(List.of(position(
            "SIMVENUE-001", "", "", "ag2612", "SHFE", 1, 0, 0, 0)));
        when(mapper.listStrategyPositions()).thenReturn(List.of());

        Map<String, Object> result = service.capture(request());

        assertEquals("MISMATCH", result.get("status"));
        assertTrue(((Number) result.get("issueCount")).intValue() > 0);
        verify(mapper).finishRun(anyString(), eq("MISMATCH"), eq(1), anyString());
        verify(mapper, never()).insertBaseline(any());
    }

    @Test
    void duplicateRunReturnsExistingWithoutWriting() {
        when(mapper.findRunByKey(any(), any(), any())).thenReturn(Map.of(
            "run_id", "existing", "trading_day", "2026-11-11", "session_type", "DAY",
            "status", "READY", "issue_count", 0));

        Map<String, Object> result = service.capture(request());

        assertEquals(true, result.get("duplicate"));
        verify(mapper, never()).insertRun(anyString(), any(), anyString(), anyString(),
            anyString(), any(), anyString());
    }

    private void stubBase() {
        when(mapper.findRunByKey(any(), any(), any())).thenReturn(null);
        when(mapper.listTradingAccounts()).thenReturn(List.of("SIMVENUE-001"));
        when(mapper.listManualPositions()).thenReturn(List.of());
        when(mapper.listDailyStates()).thenReturn(List.of());
        when(mapper.listActiveDeployments()).thenReturn(List.of());
        when(mapper.listStrategyVersions()).thenReturn(List.of(Map.of(
            "strategy_id", "PAIR-A", "current_version", "v0.1.0")));
        when(mapper.listSnapshots(anyString())).thenReturn(List.of());
    }

    private CloseSnapshotService.Request request() {
        return new CloseSnapshotService.Request(LocalDate.of(2026, 11, 11), "DAY",
            "2026-11-11:DAY:test", "TEST", cutoff, cutoff);
    }

    private static Map<String, Object> position(String account, String strategy, String book,
                                                 String instrument, String exchange,
                                                 int longQty, int shortQty, int todayLong,
                                                 int todayShort) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("account_id", account);
        row.put("strategy_id", strategy);
        row.put("book_id", book);
        row.put("instrument_id", instrument);
        row.put("exchange", exchange);
        row.put("long_qty", longQty);
        row.put("short_qty", shortQty);
        row.put("today_long", todayLong);
        row.put("today_short", todayShort);
        row.put("yesterday_long", 0);
        row.put("yesterday_short", 0);
        row.put("avg_price", 0.0);
        return row;
    }
}
