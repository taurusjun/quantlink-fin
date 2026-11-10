package com.quantlink.fin.control.aeron;

import com.quantlink.fin.control.ledger.ExecutionLedgerService;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.TradingCalendarService;
import com.quantlink.fin.control.telemetry.TelemetryService;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AeronOrderUpdateConsumerTest {
    private final AeronOrderMapper orders = mock(AeronOrderMapper.class);
    private final SystemAlertMapper alerts = mock(SystemAlertMapper.class);
    private final AeronOrderUpdateConsumer consumer = new AeronOrderUpdateConsumer(
        orders, mock(AuditMapper.class), mock(ExecutionLedgerService.class),
        mock(TelemetryService.class), mock(MarketDataBroadcaster.class),
        mock(TradingCalendarService.class), alerts, false, "");

    @Test
    void fencingMismatchMarksFencedAndRaisesAlert() {
        when(orders.findOrder(7L)).thenReturn(Map.of(
            "fencing_token", 11L,
            "deployment_generation", 1L,
            "order_epoch", 0L));
        OrderUpdateV2Decoder update = mock(OrderUpdateV2Decoder.class);
        when(update.clientOrderId()).thenReturn(7L);
        when(update.fencingToken()).thenReturn(12L);
        when(update.deploymentGeneration()).thenReturn(1L);
        when(update.orderEpoch()).thenReturn(0L);

        assertTrue(consumer.rejectIfStale(update));
        verify(orders).markRejectedUpdate(eq(7L), eq("FENCED"),
            contains("fencing token mismatch"));
        verify(alerts).raise(eq("ORDER_FENCED"), eq("P1"),
            contains("fencing token mismatch"), eq(7.0), anyString());
    }

    @Test
    void oldGenerationMarksStaleAndRaisesAlert() {
        when(orders.findOrder(8L)).thenReturn(Map.of(
            "fencing_token", 0L,
            "deployment_generation", 5L,
            "order_epoch", 0L));
        OrderUpdateV2Decoder update = mock(OrderUpdateV2Decoder.class);
        when(update.clientOrderId()).thenReturn(8L);
        when(update.fencingToken()).thenReturn(0L);
        when(update.deploymentGeneration()).thenReturn(4L);
        when(update.orderEpoch()).thenReturn(0L);

        assertTrue(consumer.rejectIfStale(update));
        verify(orders).markRejectedUpdate(eq(8L), eq("STALE_UPDATE"),
            contains("deployment generation behind"));
        verify(alerts).raise(eq("ORDER_STALE_UPDATE"), eq("P1"),
            contains("deployment generation behind"), eq(8.0), anyString());
    }

    @Test
    void currentGenerationIsAccepted() {
        when(orders.findOrder(9L)).thenReturn(Map.of(
            "fencing_token", 11L,
            "deployment_generation", 5L,
            "order_epoch", 3L));
        OrderUpdateV2Decoder update = mock(OrderUpdateV2Decoder.class);
        when(update.clientOrderId()).thenReturn(9L);
        when(update.fencingToken()).thenReturn(11L);
        when(update.deploymentGeneration()).thenReturn(5L);
        when(update.orderEpoch()).thenReturn(3L);

        assertTrue(!consumer.rejectIfStale(update));
    }
}
