package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.OptionPanelMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OptionPanelControllerTest {
    private final OptionPanelMapper mapper = mock(OptionPanelMapper.class);
    private final MarketDataBroadcaster broadcaster = mock(MarketDataBroadcaster.class);
    private final OptionPanelController controller = new OptionPanelController(mapper, broadcaster);

    /** One chain snapshot as the runtime publishes it. */
    private static Map<String, Object> snapshot() {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("instrumentId", "ag2702C11000");
        call.put("call", true);
        call.put("strike", 11000.0);
        call.put("bid", 800.0);
        call.put("bidVol", 0.2812);
        call.put("askVol", 0.2903);
        call.put("eventTimeMs", 1796707920036L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chainId", "ag2702");
        body.put("version", 41);
        body.put("publishedAt", 1796707920036L);
        body.put("tradingDay", 20261208);
        body.put("expiryDate", "2027-01-25");
        body.put("futures", Map.of("instrumentId", "ag2702", "mid", 10937.5));
        body.put("options", List.of(call));
        return body;
    }

    @Test
    void aSnapshotIsStoredAndForwardedUnchanged() {
        Map<String, Object> body = snapshot();
        Map<String, Object> reply = controller.publish(body);

        assertEquals(Map.of("stored", true, "chainId", "ag2702", "options", 1), reply);
        verify(mapper).upsert(eq("ag2702"), eq("ag2702"), eq(20261208), eq("2027-01-25"), eq(41L),
            eq(Instant.ofEpochMilli(1796707920036L)), anyString(), eq(1));
        // the event is the snapshot plus its type and age; no value of it is recomputed
        verify(broadcaster).broadcast(argThat(event ->
            event.contains("\"type\":\"option_panel\"")
                && event.contains("\"ageMs\":0")
                && event.contains("\"bidVol\":0.2812")
                && event.contains("\"mid\":10937.5")));
    }

    @Test
    void aSnapshotWithoutAChainIsRejected() {
        Map<String, Object> body = snapshot();
        body.remove("chainId");
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
            () -> controller.publish(body));
        assertEquals(400, error.getStatusCode().value());
        verify(mapper, org.mockito.Mockito.never())
            .upsert(anyString(), anyString(), anyInt(), anyString(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(), anyString(), anyInt());
    }

    @Test
    void aSnapshotWithoutAStoredExpiryIsAccepted() {
        Map<String, Object> body = snapshot();
        body.remove("expiryDate");
        body.remove("tradingDay");
        assertEquals(1, controller.publish(body).get("options"));
        verify(mapper).upsert(eq("ag2702"), eq("ag2702"), isNull(), eq(""), eq(41L),
            org.mockito.ArgumentMatchers.any(), anyString(), eq(1));
    }

    @Test
    void theChainListCarriesTheAgeOfEachSnapshot() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("chain_id", "ag2702");
        row.put("underlying_id", "ag2702");
        row.put("contract_count", 40);
        row.put("age_ms", java.math.BigDecimal.valueOf(1234));
        when(mapper.listChains()).thenReturn(List.of(row));
        Map<String, Object> view = controller.chains().get(0);
        assertEquals(1234L, view.get("ageMs"));
        assertFalse(view.containsKey("age_ms"));
    }

    @Test
    void aStoredChainIsReturnedAsPublished() {
        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("snapshot", "{\"chainId\":\"ag2702\",\"options\":[]}");
        stored.put("received_at", "2026-12-08 14:05:00+08");
        stored.put("age_ms", 500);
        when(mapper.findChain("ag2702")).thenReturn(stored);
        Map<String, Object> chain = controller.chain("ag2702");
        assertEquals("ag2702", chain.get("chainId"));
        assertEquals(List.of(), chain.get("options"));
        assertEquals(500L, chain.get("ageMs"));
        assertTrue(chain.containsKey("receivedAt"));
    }

    @Test
    void anUnknownChainIsANotFound() {
        when(mapper.findChain("ag9999")).thenReturn(null);
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
            () -> controller.chain("ag9999"));
        assertEquals(404, error.getStatusCode().value());
    }
}
