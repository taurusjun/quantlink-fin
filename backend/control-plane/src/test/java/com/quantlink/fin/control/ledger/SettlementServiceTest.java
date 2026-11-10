package com.quantlink.fin.control.ledger;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.BookPositionMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettlementServiceTest {
    private final AeronOrderMapper orders = mock(AeronOrderMapper.class);
    private final InstrumentMarginMapper margins = mock(InstrumentMarginMapper.class);
    private final StrategyPositionMapper strategyPositions = mock(StrategyPositionMapper.class);
    private final BookPositionMapper bookPositions = mock(BookPositionMapper.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final SettlementService service = new SettlementService(
        orders, margins, strategyPositions, bookPositions, ledger);

    @Test
    void settlesLongAndShortSeparately() {
        when(orders.findSettlement("TEST-001", 20261109)).thenReturn(null);
        when(orders.listPositions("TEST-001")).thenReturn(List.of(position()));
        when(orders.findMultiplier("ag2612")).thenReturn(10.0);
        when(margins.find("TEST-001", "ag2612", "SPECULATION")).thenReturn(marginRate());

        SettlementService.Result result = service.settle("TEST-001", 20261109,
            Map.of("ag2612", 120.0));

        assertEquals(300.0, result.totalPnl(), 1e-9);
        assertEquals(360.0, result.margin(), 1e-9);
        verify(ledger).recordRealizedPnl(eq("TEST-001"),
            eq("SETTLE-TEST-001-20261109-ag2612"), eq(300.0));
        verify(orders).upsertPositionLedger("TEST-001", "ag2612", 2, 1,
            0, 0, 2, 1, 120.0, 120.0, 120.0);
        verify(orders).updateAccountMargin("TEST-001", 360.0);
        verify(strategyPositions).rollover("TEST-001");
        verify(bookPositions).rollover("TEST-001");
    }

    @Test
    void repeatedSettlementReturnsHistoryWithoutMovingCash() {
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("total_pnl", 12.0);
        existing.put("margin", 34.0);
        when(orders.findSettlement("TEST-001", 20261109)).thenReturn(existing);

        SettlementService.Result result = service.settle("TEST-001", 20261109, Map.of());

        assertEquals(12.0, result.totalPnl(), 1e-9);
        assertEquals(34.0, result.margin(), 1e-9);
        verify(orders, never()).updateAccountMargin(anyString(), anyDouble());
        verify(ledger, never()).recordRealizedPnl(anyString(), anyString(), anyDouble());
    }

    private static Map<String, Object> position() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("instrument_id", "ag2612");
        row.put("long_qty", 2);
        row.put("short_qty", 1);
        row.put("today_long", 1);
        row.put("today_short", 1);
        row.put("yesterday_long", 1);
        row.put("yesterday_short", 0);
        row.put("avg_price", 100.0);
        row.put("long_avg_price", 100.0);
        row.put("short_avg_price", 110.0);
        return row;
    }

    private static Map<String, Object> marginRate() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("long_margin_ratio_by_money", 0.1);
        row.put("short_margin_ratio_by_money", 0.1);
        row.put("long_margin_ratio_by_volume", 0.0);
        row.put("short_margin_ratio_by_volume", 0.0);
        return row;
    }
}
