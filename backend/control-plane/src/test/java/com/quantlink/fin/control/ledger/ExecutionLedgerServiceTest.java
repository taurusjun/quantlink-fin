package com.quantlink.fin.control.ledger;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import com.quantlink.fin.control.market.BookPositionService;
import com.quantlink.fin.control.market.StrategyPositionService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionLedgerServiceTest {
    private final AeronOrderMapper orders = mock(AeronOrderMapper.class);
    private final InstrumentMarginMapper margins = mock(InstrumentMarginMapper.class);
    private final StrategyPositionService strategyPositions = mock(StrategyPositionService.class);
    private final BookPositionService bookPositions = mock(BookPositionService.class);
    private final LedgerService ledger = mock(LedgerService.class);
    private final TelemetryService telemetry = mock(TelemetryService.class);
    private final ExecutionLedgerService service = new ExecutionLedgerService(
        orders, margins, strategyPositions, bookPositions, ledger, telemetry);

    @Test
    void appliesOneTradeAtomicallyAndIgnoresDuplicate() {
        when(orders.findOrder(1L)).thenReturn(order());
        when(orders.findFee("SIMLOCAL-001", "ag2612")).thenReturn(fee());
        when(orders.findMultiplier("ag2612")).thenReturn(15.0);
        when(orders.findPositionLedger("SIMLOCAL-001", "ag2612")).thenReturn(position(0, 0));
        when(orders.listPositionLedger("SIMLOCAL-001")).thenReturn(List.of(position(15, 0)));
        when(orders.insertTradeIfAbsent(anyString(), eq("SIMLOCAL-001"), eq("2026-11-09"),
            eq(1L), eq("ag2612"), eq("B"), eq(11800.0), eq(15), anyDouble(), eq("req-1")))
            .thenReturn(1);

        boolean applied = service.applyTrade("CTP-1", 1L, "ag2612", "B",
            11800.0, 15, "req-1", "SIMLOCAL-001");

        org.junit.jupiter.api.Assertions.assertTrue(applied);
        verify(orders).reconcileOrderFillFromTrades(1L);
        verify(ledger).recordFee(eq("SIMLOCAL-001"), anyString(), anyDouble());
        verify(ledger).recordRealizedPnl(eq("SIMLOCAL-001"), anyString(), anyDouble());
        verify(strategyPositions).applyFill(eq("TEST-STRAT-PAIR-01"),
            eq("SIMLOCAL-001"), eq("ag2612"), eq("B"), eq("OPEN"), eq(15), eq(11800.0),
            anyDouble());
        verify(orders).upsertPositionLedger(eq("SIMLOCAL-001"), eq("ag2612"),
            eq(15), eq(0), eq(15), eq(0), eq(0), eq(0),
            eq(11800.0), eq(11800.0), eq(0.0));

        when(orders.insertTradeIfAbsent(anyString(), anyString(), anyString(),
            anyLong(), anyString(), anyString(), anyDouble(), anyInt(), anyDouble(),
            anyString())).thenReturn(0);
        org.junit.jupiter.api.Assertions.assertFalse(service.applyTrade(
            "CTP-1", 1L, "ag2612", "B", 11800.0, 15, "req-1", "SIMLOCAL-001"));
        verify(ledger, never()).recordFee(eq("SIMLOCAL-001"), eq("CTP-1"), anyDouble());
    }

    @Test
    void missingFeeBooksZeroAndStillAppliesTheFill() {
        when(orders.findOrder(1L)).thenReturn(order());
        when(orders.findFee("SIMLOCAL-001", "ag2612")).thenReturn(null);
        when(orders.findMultiplier("ag2612")).thenReturn(15.0);
        when(orders.findPositionLedger("SIMLOCAL-001", "ag2612")).thenReturn(position(0, 0));
        when(orders.listPositionLedger("SIMLOCAL-001")).thenReturn(List.of(position(15, 0)));
        when(orders.insertTradeIfAbsent(anyString(), eq("SIMLOCAL-001"), eq("2026-11-09"),
            eq(1L), eq("ag2612"), eq("B"), eq(11800.0), eq(15), eq(0.0), eq("req-1")))
            .thenReturn(1);

        boolean applied = service.applyTrade("CTP-2", 1L, "ag2612", "B",
            11800.0, 15, "req-1", "SIMLOCAL-001");

        org.junit.jupiter.api.Assertions.assertTrue(applied);
        verify(ledger).recordFee(eq("SIMLOCAL-001"), anyString(), eq(0.0));
        verify(ledger).recordRealizedPnl(eq("SIMLOCAL-001"), anyString(), anyDouble());
    }

    @Test
    void missingOrderRecordsUnassignedInsteadOfDroppingTheFill() {
        when(orders.findOrder(9L)).thenReturn(null);
        when(orders.findCounterpartyForAccount("SIMLOCAL-001")).thenReturn("SIMLOCAL");
        when(orders.findExchange("ag2612")).thenReturn("SHFE");

        boolean applied = service.applyTrade("CTP-9", 9L, "ag2612", "B",
            11800.0, 5, "req-9", "SIMLOCAL-001");

        org.junit.jupiter.api.Assertions.assertFalse(applied);
        verify(orders).insertUnassignedTrade(eq("CTP-9"), eq(9L), eq("SIMLOCAL-001"),
            eq("SIMLOCAL"), eq("SHFE"), eq("ag2612"), eq("B"), eq(11800.0), eq(5),
            eq("AERON"));
        verify(orders, never()).insertTradeIfAbsent(anyString(), anyString(), anyString(),
            anyLong(), anyString(), anyString(), anyDouble(), anyInt(), anyDouble(),
            anyString());
    }

    @Test
    void closeTodayUsesCloseTodayRateAndCtpFeeFormula() {
        Map<String, Object> closeTodayOrder = order();
        closeTodayOrder.put("offset_flag", "CLOSE_TODAY");
        when(orders.findOrder(2L)).thenReturn(closeTodayOrder);
        Map<String, Object> rates = fee();
        rates.put("fee_money_open", 0.001);
        rates.put("fee_money_close", 0.002);
        rates.put("fee_money_close_today", 0.003);
        rates.put("fee_volume_open", 1.0);
        rates.put("fee_volume_close", 2.0);
        rates.put("fee_volume_close_today", 3.0);
        when(orders.findFee("SIMLOCAL-001", "ag2612")).thenReturn(rates);
        when(orders.findMultiplier("ag2612")).thenReturn(15.0);
        when(orders.findPositionLedger("SIMLOCAL-001", "ag2612")).thenReturn(position(0, 15));
        when(orders.listPositionLedger("SIMLOCAL-001")).thenReturn(List.of(position(0, 13)));
        when(orders.insertTradeIfAbsent(anyString(), eq("SIMLOCAL-001"), eq("2026-11-09"),
            eq(2L), eq("ag2612"), eq("B"), eq(11800.0), eq(2), anyDouble(), eq("req-2")))
            .thenReturn(1);

        service.applyTrade("CTP-3", 2L, "ag2612", "B",
            11800.0, 2, "req-2", "SIMLOCAL-001");

        ArgumentCaptor<Double> feeCaptor = ArgumentCaptor.forClass(Double.class);
        verify(orders).insertTradeIfAbsent(anyString(), eq("SIMLOCAL-001"), eq("2026-11-09"),
            eq(2L), eq("ag2612"), eq("B"), eq(11800.0), eq(2), feeCaptor.capture(),
            eq("req-2"));
        // qty * (price * multiplier * money_ratio + volume_fee)
        org.junit.jupiter.api.Assertions.assertEquals(1068.0, feeCaptor.getValue(), 1e-9);
    }

    private static Map<String, Object> order() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("account_id", "SIMLOCAL-001");
        row.put("instrument_id", "ag2612");
        row.put("side", "B");
        row.put("offset_flag", "OPEN");
        row.put("strategy_id", "TEST-STRAT-PAIR-01");
        row.put("trading_day", "2026-11-09");
        return row;
    }

    private static Map<String, Object> fee() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("fee_money_open", 0.0);
        row.put("fee_money_close", 0.0);
        row.put("fee_money_close_today", 0.0);
        row.put("fee_volume_open", 0.0001);
        row.put("fee_volume_close", 0.0001);
        row.put("fee_volume_close_today", 0.0001);
        row.put("multiplier", 15.0);
        return row;
    }

    private static Map<String, Object> position(int longQty, int shortQty) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("instrument_id", "ag2612");
        row.put("long_qty", longQty);
        row.put("short_qty", shortQty);
        row.put("today_long", longQty);
        row.put("today_short", shortQty);
        row.put("yesterday_long", 0);
        row.put("yesterday_short", 0);
        row.put("avg_price", longQty == 0 ? 0.0 : 11800.0);
        row.put("long_avg_price", longQty == 0 ? 0.0 : 11800.0);
        row.put("short_avg_price", shortQty == 0 ? 0.0 : 11800.0);
        return row;
    }
}
