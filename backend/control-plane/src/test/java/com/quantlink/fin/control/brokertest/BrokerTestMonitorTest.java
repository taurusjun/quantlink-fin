package com.quantlink.fin.control.brokertest;

import com.quantlink.fin.control.mapper.BrokerTestMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BrokerTestMonitorTest {
    private final BrokerTestMapper mapper = mock(BrokerTestMapper.class);
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final BrokerTestMonitor monitor = new BrokerTestMonitor(mapper, broadcaster, "TEST-GUOSHENG");

    private void stored(int count, Long openAlert, int peak) {
        Map<String, Object> row = new HashMap<>(Map.of("metric", "ORDER_COUNT", "threshold", 5, "window_seconds", 60,
            "enabled", true, "updated_at", 1L, "window_count", (long) count, "peak_count", peak));
        row.put("alert_id", openAlert);
        when(mapper.rules("TEST-GUOSHENG")).thenReturn(List.of(row));
    }

    @Test
    void withoutATestAccountNothingRuns() {
        BrokerTestMonitor off = new BrokerTestMonitor(mapper, broadcaster, "");
        off.evaluate();
        off.duplicateOrder("", "S1", "ag2702", "BUY", 1, 1L);
        assertFalse(off.status().enabled());
        assertThrows(ResponseStatusException.class, () -> off.update("ORDER_COUNT", 5, 60, true));
        verifyNoInteractions(mapper, broadcaster);
    }

    @Test
    void firesAtTheThresholdOnce() {
        when(mapper.openAlert(anyString(), anyString(), anyInt(), anyInt(), anyInt())).thenReturn(1);
        stored(5, null, 0);
        monitor.evaluate();
        verify(mapper).openAlert("TEST-GUOSHENG", "ORDER_COUNT", 5, 60, 5);
        verify(broadcaster).broadcast(argThat(event -> event.contains("\"fired\":[\"ORDER_COUNT\"]")));
        stored(5, 9L, 5);
        monitor.evaluate();
        verify(mapper, times(1)).openAlert(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        verify(broadcaster, times(1)).broadcast(anyString());
        stored(8, 9L, 5);
        monitor.evaluate();
        verify(mapper).raisePeak(9L, 8);
    }

    @Test
    void aWarningLeftOpenByARestartIsResolved() {
        stored(0, 9L, 6);
        new BrokerTestMonitor(mapper, broadcaster, "TEST-GUOSHENG").evaluate();
        verify(mapper).resolveAlert(9L);
    }

    @Test
    void aFailedWriteIsRetried() {
        stored(5, null, 0);
        when(mapper.openAlert(anyString(), anyString(), anyInt(), anyInt(), anyInt()))
            .thenThrow(new IllegalStateException("db down")).thenReturn(1);
        monitor.evaluate();
        verify(broadcaster, never()).broadcast(anyString());
        monitor.evaluate();
        verify(broadcaster).broadcast(argThat(event -> event.contains("\"fired\":[\"ORDER_COUNT\"]")));
    }

    @Test
    void onlyTheTestAccountsDuplicatesAreRecordedAndAFailureDoesNotReachTheOrder() {
        monitor.duplicateOrder("SIMVENUE-001", "S1", "ag2702", "BUY", 8000, 1L);
        verifyNoInteractions(mapper);
        when(mapper.insertDuplicate("TEST-GUOSHENG", "S1", "ag2702", "BUY", 8000, 2L))
            .thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> monitor.duplicateOrder("TEST-GUOSHENG", "S1", "ag2702", "BUY", 8000, 2L));
        verify(mapper).insertDuplicate("TEST-GUOSHENG", "S1", "ag2702", "BUY", 8000, 2L);
    }
}
