package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StrategyIndicatorOwnershipTest {
    private final StrategyCenterMapper mapper = mock(StrategyCenterMapper.class);

    @Test
    void sharedAndOwnedIndicatorsAreAllowed() {
        when(mapper.indicatorOwners(anyList())).thenReturn(List.of(
            Map.of("id", "global-1"),
            Map.of("id", "owned-1", "strategy_id", "STRAT-A")));

        assertDoesNotThrow(() -> StrategyIndicatorOwnership.validate(mapper, "STRAT-A",
            "{\"indicators\":[\"global-1\",\"owned-1\"]}"));
    }

    @Test
    void foreignIndicatorIsRejected() {
        when(mapper.indicatorOwners(anyList())).thenReturn(List.of(
            Map.of("id", "foreign-1", "strategy_id", "STRAT-B")));

        assertThrows(IllegalArgumentException.class,
            () -> StrategyIndicatorOwnership.validate(mapper, "STRAT-A",
                "{\"indicators\":[\"foreign-1\"]}"));
    }

    @Test
    void missingIndicatorIsRejected() {
        when(mapper.indicatorOwners(anyList())).thenReturn(List.of());

        assertThrows(IllegalArgumentException.class,
            () -> StrategyIndicatorOwnership.validate(mapper, "STRAT-A",
                "{\"indicators\":[\"missing-1\"]}"));
    }
}
