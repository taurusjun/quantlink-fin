package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CentreAdjustmentControllerTest {
    private final CentreAdjustmentMapper mapper = mock(CentreAdjustmentMapper.class);
    private final AuditMapper audit = mock(AuditMapper.class);
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final CentreAdjustmentController controller = new CentreAdjustmentController(mapper, audit, broadcaster);

    private static Map<String, Object> row(long revision) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("chain_id", "PL612");
        row.put("revision", revision);
        row.put("offsets", "{\"9600\":0.005}");
        row.put("batch", null);
        row.put("expiry_kind", "PERIOD");
        row.put("reason", "r");
        row.put("operator", "t1");
        row.put("request_id", "");
        row.put("base_revision", revision - 1);
        return row;
    }

    private static CentreAdjustmentController.ChangeRequest request(long base, Map<String, Double> offsets,
                                                                     String kind, String day) {
        return new CentreAdjustmentController.ChangeRequest(base, offsets, Map.of("a", 0.5, "F", 9526.5),
            kind, day, " 翼部拟合偏低 ");
    }

    @Test
    void aConfirmationIsTheChainsNextRevisionWithSortedNonZeroOffsets() {
        when(mapper.latest("PL612")).thenReturn(row(6));
        Map<String, Double> offsets = new LinkedHashMap<>();
        offsets.put("9700", 0.004);
        offsets.put("9600.0", 0.005);
        offsets.put("9800", 0.0);
        Map<String, Object> out = controller.change("PL612", request(6, offsets, "DAY_CLOSE", "2026-12-21"), null);
        assertEquals(7L, out.get("revision"));
        assertEquals(2, out.get("strikes"));
        verify(mapper).insert(eq("PL612"), eq(7L), eq("{\"9600\":0.005,\"9700\":0.004}"),
            argThat(batch -> batch.contains("\"a\":0.5")), eq("DAY_CLOSE"), eq(LocalDate.of(2026, 12, 21)),
            eq("翼部拟合偏低"), eq("system"), anyString(), eq(6L));
        verify(audit).insertWithRequest(eq("system"), eq("CENTRE_ADJUST"), eq("PL612"), anyString(), anyString());
        verify(broadcaster).broadcast(argThat(event -> event.contains("\"type\":\"centre_adjustments\"")));
    }

    @Test
    void theFirstVersionOfAChainIsRevisionOneAndAnEmptyMapIsAReset() {
        controller.change("PL612", request(0, Map.of("9600", 0.01), "PERIOD", null), null);
        verify(mapper).insert(eq("PL612"), eq(1L), anyString(), anyString(), eq("PERIOD"), isNull(), anyString(),
            anyString(), anyString(), eq(0L));
        when(mapper.latest("PL612")).thenReturn(row(1));
        controller.change("PL612", request(1, Map.of(), "PERIOD", null), null);
        verify(mapper).insert(eq("PL612"), eq(2L), eq("{}"), anyString(), eq("PERIOD"), isNull(), anyString(),
            anyString(), anyString(), eq(1L));
    }

    @Test
    void aChangeOnAnOldRevisionIsAConflict() {
        when(mapper.latest("PL612")).thenReturn(row(7));
        ResponseStatusException stale = assertThrows(ResponseStatusException.class,
            () -> controller.change("PL612", request(6, Map.of("9600", 0.01), "PERIOD", null), null));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        // two traders on the same base: the database's unique key refuses the second
        when(mapper.insert(anyString(), anyLong(), anyString(), any(), anyString(), any(), anyString(), anyString(),
            anyString(), anyLong())).thenThrow(new DuplicateKeyException("taken"));
        ResponseStatusException raced = assertThrows(ResponseStatusException.class,
            () -> controller.change("PL612", request(7, Map.of("9600", 0.01), "PERIOD", null), null));
        assertEquals(HttpStatus.CONFLICT, raced.getStatusCode());
    }

    @Test
    void invalidInputIsRefusedBeforeAnythingIsWritten() {
        Map<String, Double> big = Map.of("9600", 0.0301);
        for (CentreAdjustmentController.ChangeRequest bad : List.of(
            request(0, big, "PERIOD", null),
            request(0, Map.of("abc", 0.01), "PERIOD", null),
            request(0, Map.of("-5", 0.01), "PERIOD", null),
            request(0, Map.of("9600", 0.01), "UNTIL_REVOKED", null),
            request(0, Map.of("9600", 0.01), "DAY_CLOSE", null),
            request(0, Map.of("9600", 0.01), "DAY_CLOSE", "21/12/2026"),
            request(0, Map.of("9600", 0.01), "PERIOD", "2026-12-21"),
            request(0, null, "PERIOD", null),
            new CentreAdjustmentController.ChangeRequest(0, Map.of("9600", 0.01), null, "PERIOD", null, " "))) {
            assertThrows(ResponseStatusException.class, () -> controller.change("PL612", bad, null));
        }
        assertThrows(ResponseStatusException.class,
            () -> controller.change("PL 612", request(0, Map.of("9600", 0.01), "PERIOD", null), null));
        verify(mapper, never()).insert(anyString(), anyLong(), anyString(), any(), anyString(), any(), anyString(),
            anyString(), anyString(), anyLong());
        // exactly three vol points is allowed
        controller.change("PL612", request(0, Map.of("9600", -0.03), "PERIOD", null), null);
    }

    @Test
    void theCentreServicesReceiptMarksTheRevision() {
        when(mapper.markApplied("PL612", 7)).thenReturn(1);
        controller.receipt(new CentreAdjustmentController.Receipt("PL612", 7, "APPLIED"));
        verify(mapper).markApplied("PL612", 7);
        verify(broadcaster).broadcast(anyString());
        controller.receipt(new CentreAdjustmentController.Receipt("PL612", 7, "EXPIRED"));
        verify(mapper).markExpired("PL612", 7);
        assertThrows(ResponseStatusException.class,
            () -> controller.receipt(new CentreAdjustmentController.Receipt("PL612", 7, "DONE")));
        assertThrows(ResponseStatusException.class,
            () -> controller.receipt(new CentreAdjustmentController.Receipt("PL612", 0, "APPLIED")));
    }

    @Test
    void theCentreServiceReadsEveryChainInOneQuery() {
        when(mapper.latestOfChains(List.of("PL612", "AG2702"))).thenReturn(List.of(row(3)));
        List<Map<String, Object>> out = controller.currentOfChains("PL612, AG2702,");
        assertEquals(1, out.size());
        assertEquals(3L, out.get(0).get("revision"));
        assertEquals(Map.of("9600", 0.005), out.get(0).get("offsets"));
    }
}
