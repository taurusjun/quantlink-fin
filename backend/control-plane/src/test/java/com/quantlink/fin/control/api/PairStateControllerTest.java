package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.PairStateMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PairStateControllerTest {
    private final PairStateMapper mapper = mock(PairStateMapper.class);
    private final PairStateController controller =
        new PairStateController(mapper, mock(MarketDataBroadcaster.class));

    @Test
    void stalePairStateIsMarked() {
        when(mapper.findPairState("S1")).thenReturn(List.of(Map.of(
            "strategy_id", "S1",
            "ors_id", "ors-simvenue-001",
            "state_json", "{}",
            "updated_at", new Timestamp(System.currentTimeMillis() - 120_000))));

        Map<String, Object> state = controller.get("S1");
        assertTrue((Boolean) state.get("stale"));
        assertTrue(((Number) state.get("ageMs")).longValue() >= 120_000);
    }

    @Test
    void freshPairStateIsNotStale() {
        when(mapper.findPairState("S2")).thenReturn(List.of(Map.of(
            "strategy_id", "S2",
            "ors_id", "ors-simvenue-001",
            "state_json", "{}",
            "updated_at", new Timestamp(System.currentTimeMillis()))));

        Map<String, Object> state = controller.get("S2");
        assertFalse((Boolean) state.get("stale"));
        assertEquals(-1L, ((Number) controller.get("missing").get("ageMs")).longValue());
    }
}
