package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.CtpSnapshotMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class CtpSnapshotServiceTest {
    private final CtpSnapshotMapper mapper = mock(CtpSnapshotMapper.class);
    private final CtpSnapshotService service = new CtpSnapshotService(mapper);

    @Test
    void duplicateCtpOrderRowsKeepLastObservation() {
        service.replaceOrders("TEST-001", List.of(
            new CtpSnapshotService.OrderRow(1L, "ag2612", "SHFE", "SYS-1", "OPEN",
                11800.0, 15, 5, 10, "20261109"),
            new CtpSnapshotService.OrderRow(1L, "ag2612", "SHFE", "SYS-1", "FILLED",
                11800.0, 15, 15, 0, "20261109")), 789L);

        verify(mapper).insertOrder("TEST-001", 1L, "ag2612", "SHFE", "SYS-1", "FILLED",
            11800.0, 15, 15, 0, "20261109", 789L);
        verify(mapper).upsertState("TEST-001", "ORDERS", 789L);
    }

    @Test
    void replacesOrdersAndTradesWithStateEvenWhenEmpty() {
        service.replaceOrders("TEST-001", List.of(
            new CtpSnapshotService.OrderRow(1L, "ag2612", "SHFE", "SYS-1", "OPEN",
                11800.0, 15, 5, 10, "20261109")), 123L);
        service.replaceTrades("TEST-001", List.of(), 456L);

        verify(mapper).deleteOrders("TEST-001");
        verify(mapper).insertOrder("TEST-001", 1L, "ag2612", "SHFE", "SYS-1", "OPEN",
            11800.0, 15, 5, 10, "20261109", 123L);
        verify(mapper).upsertState("TEST-001", "ORDERS", 123L);
        verify(mapper).deleteTrades("TEST-001");
        verify(mapper).upsertState("TEST-001", "TRADES", 456L);
    }
}
