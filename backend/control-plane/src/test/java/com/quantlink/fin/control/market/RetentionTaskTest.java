package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.RetentionMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RetentionTaskTest {
    private final RetentionMapper mapper = mock(RetentionMapper.class);
    private final SystemAlertMapper alerts = mock(SystemAlertMapper.class);

    @Test
    void prunesAndRaisesWhenBudgetExceeded() {
        RetentionTask task = new RetentionTask(mapper, alerts, 14, 30, 30, 2_000_000);
        when(mapper.deleteIndicatorHistory(14)).thenReturn(3);
        when(mapper.deletePnlSnapshots(30)).thenReturn(4);
        when(mapper.deleteReconciliationRuns(30)).thenReturn(5);
        when(mapper.indicatorHistoryBytes()).thenReturn(2_000_000L);
        when(mapper.pnlSnapshotBytes()).thenReturn(1_000_000L);
        when(mapper.reconciliationRunsBytes()).thenReturn(1_000_000L);

        task.prune();

        verify(mapper).deleteIndicatorHistory(14);
        verify(mapper).deletePnlSnapshots(30);
        verify(mapper).deleteReconciliationRuns(30);
        verify(alerts).raise(eq("RETENTION_TABLE_SIZE"), eq("P2"),
            anyString(), anyDouble(), anyString());
    }

    @Test
    void resolvesWhenUnderBudget() {
        RetentionTask task = new RetentionTask(mapper, alerts, 14, 30, 30, 10_000_000);
        when(mapper.indicatorHistoryBytes()).thenReturn(1024L);
        when(mapper.pnlSnapshotBytes()).thenReturn(1024L);
        when(mapper.reconciliationRunsBytes()).thenReturn(1024L);

        task.prune();

        verify(alerts).resolve("RETENTION_TABLE_SIZE");
    }
}
