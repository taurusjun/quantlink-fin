package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StrategyPositionServiceTest {
    private final StrategyPositionMapper mapper = mock(StrategyPositionMapper.class);
    private final StrategyPositionService service = new StrategyPositionService(mapper);

    @Test
    void closeableUsesStricterStrategyAndAccountLimit() {
        when(mapper.findContext(anyString(), anyString(), anyString())).thenReturn(context());
        when(mapper.find(anyString(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(position(2, 0, 0, 0));
        when(mapper.findForUpdate(anyString(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(position(2, 0, 0, 0));
        when(mapper.findAccountPosition(anyString(), anyString()))
            .thenReturn(position(8, 0, 0, 0));

        assertEquals(2, service.closeable("S-A", "ACC", "ag2612", "S", "CLOSE"));
        assertEquals(2, service.closeable("S-A", "ACC", "ag2612", "S", "CLOSE_TODAY"));
    }

    @Test
    void applyFillRejectsCloseAboveAttribution() {
        when(mapper.findContext(anyString(), anyString(), anyString())).thenReturn(context());
        when(mapper.findForUpdate(anyString(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(position(2, 0, 0, 0));
        when(mapper.findAccountPosition(anyString(), anyString()))
            .thenReturn(position(10, 0, 0, 0));

        assertThrows(IllegalStateException.class,
            () -> service.applyFill("S-A", "ACC", "ag2612", "S", "CLOSE", 3, 100));

        verify(mapper, never()).upsert(any());
    }

    @Test
    void applyFillClosesOnlyAttributedQuantity() {
        Map<String, Object> current = position(2, 0, 0, 0);
        when(mapper.findContext(anyString(), anyString(), anyString())).thenReturn(context());
        when(mapper.find(anyString(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(current);
        when(mapper.findForUpdate(anyString(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(current);
        when(mapper.findAccountPosition(anyString(), anyString()))
            .thenReturn(position(10, 0, 0, 0));

        service.applyFill("S-A", "ACC", "ag2612", "S", "CLOSE", 2, 110, 5.0);

        org.mockito.ArgumentCaptor<Map<String, Object>> captor =
            org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(mapper).upsert(captor.capture());
        assertEquals(20.0, (Double) captor.getValue().get("realizedPnl"), 1e-9);
        assertEquals(5.0, (Double) captor.getValue().get("fees"), 1e-9);
        assertEquals(0, ((Number) captor.getValue().get("todayLong")).intValue());
        assertEquals(0, ((Number) captor.getValue().get("todayShort")).intValue());
    }

    private static Map<String, Object> context() {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("book_id", "11111111-1111-1111-1111-111111111111");
        context.put("counterparty_id", "SIMVENUE");
        context.put("exchange", "SHFE");
        context.put("multiplier", 1);
        context.put("position_epoch", 0);
        return context;
    }

    private static Map<String, Object> position(int todayLong, int todayShort,
                                                int yesterdayLong, int yesterdayShort) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("today_long", todayLong);
        row.put("today_short", todayShort);
        row.put("yesterday_long", yesterdayLong);
        row.put("yesterday_short", yesterdayShort);
        row.put("long_qty", todayLong + yesterdayLong);
        row.put("short_qty", todayShort + yesterdayShort);
        row.put("avg_price", 100.0);
        row.put("realized_pnl", 0.0);
        row.put("fees", 0.0);
        return row;
    }
}
