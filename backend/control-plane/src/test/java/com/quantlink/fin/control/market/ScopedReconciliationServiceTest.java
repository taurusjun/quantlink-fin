package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.CloseSnapshotMapper;
import com.quantlink.fin.control.mapper.ReconciliationMapper;
import com.quantlink.fin.control.mapper.ReconciliationStatusMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScopedReconciliationServiceTest {
    private final ReconciliationMapper mapper = mock(ReconciliationMapper.class);
    private final ReconciliationStatusMapper status = mock(ReconciliationStatusMapper.class);
    private final CloseSnapshotMapper snapshots = mock(CloseSnapshotMapper.class);
    private final ScopedReconciliationService service =
        new ScopedReconciliationService(mapper, status, snapshots, 3, 30);
    private final Instant baselineAt = Instant.parse("2026-11-11T07:05:00Z");

    @Test
    void accountUsesBaselinePlusTradesAfterBaseline() {
        when(snapshots.maxBaselineAsOf("ACCOUNT", "A")).thenReturn(baselineAt);
        when(mapper.listAccountPositionNets("A")).thenReturn(List.of(
            Map.of("instrument_id", "ag2612", "long_qty", 5, "short_qty", 0)));
        when(snapshots.findLatestBaseline("ACCOUNT", "A", "ag2612")).thenReturn(Map.of(
            "long_qty", 2, "short_qty", 0, "as_of", baselineAt));
        when(mapper.sumAccountTradeNet("A", "ag2612", baselineAt)).thenReturn(3);
        when(mapper.listAccountFilledWithoutTrade("A", baselineAt)).thenReturn(List.of());
        when(status.find("ACCOUNT", "A")).thenReturn(null);

        service.refreshAccount("A");

        verify(status).upsert(eq("ACCOUNT"), eq("A"), eq(true), eq(0), anyString());
    }

    @Test
    void accountMismatchIsReported() {
        when(snapshots.maxBaselineAsOf("ACCOUNT", "A")).thenReturn(baselineAt);
        when(mapper.listAccountPositionNets("A")).thenReturn(List.of(
            Map.of("instrument_id", "ag2612", "long_qty", 9, "short_qty", 0)));
        when(snapshots.findLatestBaseline("ACCOUNT", "A", "ag2612")).thenReturn(Map.of(
            "long_qty", 2, "short_qty", 0, "as_of", baselineAt));
        when(mapper.sumAccountTradeNet("A", "ag2612", baselineAt)).thenReturn(3);
        when(mapper.listAccountFilledWithoutTrade("A", baselineAt)).thenReturn(List.of());
        when(status.find("ACCOUNT", "A")).thenReturn(null);

        service.refreshAccount("A");

        verify(status).upsert(eq("ACCOUNT"), eq("A"), eq(false), eq(1), anyString());
    }
}
