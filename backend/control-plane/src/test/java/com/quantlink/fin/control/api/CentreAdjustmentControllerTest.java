package com.quantlink.fin.control.api;

import com.quantlink.fin.control.centre.CentreServiceRegistry;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CentreAdjustmentControllerTest {
    private final CentreAdjustmentMapper mapper = mock(CentreAdjustmentMapper.class);
    private final AuditMapper audit = mock(AuditMapper.class);
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final CentreServiceRegistry services = mock(CentreServiceRegistry.class);
    private final CentreAdjustmentController controller =
        new CentreAdjustmentController(mapper, audit, broadcaster, services);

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
        // an earlier revision never applied is superseded; the new one is pushed to the centre services
        verify(mapper).supersedeUnapplied("PL612", 7);
        verify(services).push(eq("PL612"), argThat(message -> message.contains("\"type\":\"centre_adjustment\"")));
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

    private static CentreAdjustmentController.Receipt receipt(String stage, String kind,
                                                              List<CentreAdjustmentController.ValueRow> values) {
        return new CentreAdjustmentController.Receipt("PL612", 7, stage, "centre-pc117", 42L, 1_766_000_000_000L,
            null, kind, values);
    }

    @Test
    void theCentreServicesReceiptIsAppendedWithTheValuesItPricedWith() {
        when(mapper.insertEvent(eq("PL612"), eq(7L), eq("APPLIED"), eq("centre-pc117"), eq(42L), any(), isNull()))
            .thenReturn(1);
        List<CentreAdjustmentController.ValueRow> values = List.of(
            new CentreAdjustmentController.ValueRow(9600, 9526.5, 0.231, 0.02, 0.251, 0.012));
        assertEquals(Map.of("stored", true), controller.receipt(receipt("APPLIED", "FIRST", values)));
        verify(mapper).insertValues(eq("PL612"), eq(7L), eq("FIRST"), eq(42L), any(),
            argThat(rows -> rows.size() == 1 && rows.get(0).get("centreAdjusted").equals(0.251)));
        verify(broadcaster).broadcast(anyString());
        // a retry stores nothing new and tells no page
        assertEquals(Map.of("stored", false), controller.receipt(receipt("RECEIVED", null, null)));
        verify(broadcaster, times(1)).broadcast(anyString());
    }

    @Test
    void aMalformedReceiptIsRefused() {
        List<CentreAdjustmentController.ValueRow> one = List.of(
            new CentreAdjustmentController.ValueRow(9600, 9526.5, 0.231, 0.02, 0.251, 0.012));
        List<CentreAdjustmentController.ValueRow> nan = List.of(
            new CentreAdjustmentController.ValueRow(9600, 9526.5, Double.NaN, 0.02, 0.251, 0.012));
        for (CentreAdjustmentController.Receipt bad : List.of(
            receipt("DONE", null, null),
            receipt("STRATEGY_APPLIED", null, null),
            receipt("TIMEOUT", null, null),
            receipt("APPLIED", null, one),
            receipt("APPLIED", "MIDDLE", one),
            receipt("APPLIED", "FIRST", nan),
            new CentreAdjustmentController.Receipt("PL612", 0, "APPLIED", "c1", null, null, null, null, null),
            new CentreAdjustmentController.Receipt("PL612", 7, "APPLIED", "bad source", null, null, null, null, null),
            new CentreAdjustmentController.Receipt("PL612", 7, "APPLIED", "c1", null, null, null, "FIRST", one))) {
            assertThrows(ResponseStatusException.class, () -> controller.receipt(bad));
        }
    }

    @Test
    void aStrategysCentreUseIsAReceiptOnce() {
        when(mapper.insertEvent(eq("PL612"), eq(7L), eq("STRATEGY_APPLIED"), eq("S1"), eq(42L), any(), isNull()))
            .thenReturn(1, 0);
        assertTrue(controller.strategyApplied("PL612", 7, "S1", 42L, 1_766_000_000_000L));
        assertFalse(controller.strategyApplied("PL612", 7, "S1", 42L, 1_766_000_000_000L));
        // revision 0: the strategy prices with no adjustment, nothing to acknowledge
        assertFalse(controller.strategyApplied("PL612", 0, "S1", 43L, 1_766_000_060_000L));
        verify(broadcaster, times(1)).broadcast(anyString());
    }

    @Test
    void theChainViewCarriesReceiptsStrategiesAndTheServiceInFewQueries() {
        when(mapper.latest("PL612")).thenReturn(row(7));
        Map<String, Object> applied = new LinkedHashMap<>();
        applied.put("revision", 7L);
        applied.put("stage", "APPLIED");
        applied.put("source", "centre-pc117");
        applied.put("frame_seq", 42L);
        when(mapper.eventsOf("PL612", List.of(7L))).thenReturn(List.of(applied));
        Map<String, Object> strategy = new LinkedHashMap<>();
        strategy.put("strategy_id", "S1");
        strategy.put("revision", 6L);
        when(mapper.strategiesOfChain("PL612", CentreAdjustmentController.RUNNING_WITHIN_S))
            .thenReturn(List.of(strategy));
        when(services.status(eq("PL612"), anyLong())).thenReturn(Map.of("online", true));
        Map<String, Object> out = controller.current("PL612");
        @SuppressWarnings("unchecked")
        Map<String, Object> current = (Map<String, Object>) out.get("current");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> events = (List<Map<String, Object>>) current.get("events");
        assertEquals("APPLIED", events.get(0).get("stage"));
        assertEquals(42L, events.get(0).get("frameSeq"));
        assertEquals(List.of(Map.of("strategyId", "S1", "revision", 6L)),
            ((List<?>) out.get("strategies")).stream().map(item -> {
                Map<?, ?> map = (Map<?, ?>) item;
                return Map.of("strategyId", map.get("strategyId"), "revision", map.get("revision"));
            }).toList());
        assertEquals(Map.of("online", true), out.get("service"));
        verify(mapper, times(1)).eventsOf(anyString(), any());
    }

    @Test
    void aConnectingCentreServiceGetsTheLatestOfItsChainsInOneQuery() {
        when(mapper.latestOfChains(List.of("PL612", "AG2702"))).thenReturn(List.of(row(3)));
        String snapshot = controller.snapshot(List.of("PL612", "AG2702"));
        assertTrue(snapshot.startsWith("{\"type\":\"snapshot\",\"adjustments\":[{\"chainId\":\"PL612\",\"revision\":3"));
        assertTrue(snapshot.contains("\"offsets\":{\"9600\":0.005}"));
    }
}
