package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.LegControlMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegControlControllerTest {
    private final LegControlMapper mapper = mock(LegControlMapper.class);
    private final AuditMapper audit = mock(AuditMapper.class);
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final CentreAdjustmentController centreAdjustments = mock(CentreAdjustmentController.class);
    private final LegControlController controller = new LegControlController(mapper, audit, broadcaster, centreAdjustments);

    private static LegControlController.Change change(String id, String mode) {
        return new LegControlController.Change(id, mode, null, null, null);
    }

    @Test
    void oneRequestIsOneRevisionWithBeforeAndAfterOfEveryContract() {
        when(mapper.nextRevision("S1")).thenReturn(8L);
        when(mapper.findControl("S1", "pl2612P8800")).thenReturn(Map.of(
            "mode", "ACTIVE", "max_lots", 2, "theta_mult", 1.0));
        Map<String, Object> out = controller.change("S1", new LegControlController.ChangeRequest(" 流动性差 ",
            List.of(change("pl2612P8800", "HALT"),
                new LegControlController.Change("pl2612C10000", "CLOSE_ONLY", 0, 1, 1.5))), null);
        assertEquals(8L, out.get("revision"));
        verify(mapper).upsertControl("S1", "pl2612P8800", "HALT", null, null, 1.0, 8L, "流动性差", "system");
        verify(mapper).upsertControl("S1", "pl2612C10000", "CLOSE_ONLY", 0, 1, 1.5, 8L, "流动性差", "system");
        verify(mapper).insertHistory(eq("S1"), eq(8L), eq("pl2612P8800"),
            argThat(before -> before.contains("\"mode\":\"ACTIVE\"") && before.contains("\"maxLots\":2")),
            argThat(after -> after.contains("\"mode\":\"HALT\"")), eq("流动性差"), eq("system"), anyString());
        // a contract with no row yet has no before value
        verify(mapper).insertHistory(eq("S1"), eq(8L), eq("pl2612C10000"), isNull(),
            argThat(after -> after.contains("\"thetaMult\":1.5")), anyString(), anyString(), anyString());
        verify(audit).insertWithRequest(eq("system"), eq("LEG_CONTROL_CHANGE"), eq("S1"),
            argThat(payload -> payload.contains("\"revision\":8")), anyString());
        verify(broadcaster).broadcast(argThat(event -> event.contains("\"type\":\"leg_controls\"")));
    }

    @Test
    void invalidChangesAreRefusedBeforeAnythingIsWritten() {
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("  ", List.of(change("pl2612P8800", "HALT"))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(change("pl2612P8800", "PAUSE"))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(change("pl 2612", "HALT"))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(
                new LegControlController.Change("pl2612P8800", "ACTIVE", -1, null, null))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(
                new LegControlController.Change("pl2612P8800", "ACTIVE", null, 0, null))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(
                new LegControlController.Change("pl2612P8800", "ACTIVE", null, null, 0.0))), null));
        assertThrows(ResponseStatusException.class, () -> controller.change("S1",
            new LegControlController.ChangeRequest("r", List.of(change("pl2612P8800", "HALT"),
                change("pl2612P8800", "ACTIVE"))), null));
        verify(mapper, never()).nextRevision(anyString());
    }

    @Test
    void fillIsWrittenWithItsOrderAndOnlyNotifiedAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            controller.receipt(new LegControlController.Receipt("S1", "ORS1", List.of("ag2701"), 1, 1,
                List.of(), List.of(), List.of(), List.of(),
                List.of(new LegControlController.FillIv("SIMVENUE-001", "t1", 12L, 0.2215))));
            verify(mapper).recordFills("S1",
                List.of(new LegControlController.FillIv("SIMVENUE-001", "t1", 12L, 0.2215)));
            verify(broadcaster, never()).broadcast(argThat(event -> event.contains("fill_iv")));
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(broadcaster).broadcast(argThat(event -> event.contains("fill_iv")));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void receiptStoresRejectionsBeforeMarkingAppliedRevisions() {
        controller.receipt(new LegControlController.Receipt("S1", "ORS1", List.of("pl2612"), 9, 9,
            List.of(new LegControlController.Rejection(9, "pl2612C11200", "not an option of a configured chain")),
            List.of(Map.of("instrumentId", "pl2612P8800", "mode", "HALT")),
            List.of(new LegControlController.CentreUse("pl2612", 7, 42L, 1_766_000_000_000L),
                new LegControlController.CentreUse("ag2702", 3, 9L, 1_766_000_000_000L)),
            List.of(Map.of("chainId", "pl2612", "pnl", 120.5)), List.of()));
        var order = inOrder(mapper);
        order.verify(mapper).report(eq("S1"), eq(9L), eq(9L), eq("ORS1"), eq("pl2612"),
            argThat(legs -> legs.contains("pl2612P8800")), argThat(pnl -> pnl.contains("120.5")));
        order.verify(mapper).markRejected("S1", 9, "pl2612C11200", "not an option of a configured chain");
        order.verify(mapper).markReceived("S1", 9);
        order.verify(mapper).markApplied("S1", 9);
        // the centre adjustment the strategy prices with; a chain it does not trade is ignored
        verify(centreAdjustments).strategyApplied("pl2612", 7, "S1", 42L, 1_766_000_000_000L);
        verify(centreAdjustments, never()).strategyApplied(eq("ag2702"), anyLong(), anyString(), any(), any());
    }

    @Test
    void aReceiptAppliedAheadOfFetchedIsRefused() {
        assertThrows(ResponseStatusException.class, () -> controller.receipt(new LegControlController.Receipt(
            "S1", "ORS1", List.of("pl2612"), 3, 4, List.of(), List.of(), List.of(), List.of(), List.of())));
        verify(mapper, never()).report(anyString(), anyLong(), anyLong(), any(), any(), any(), any());
    }
}
