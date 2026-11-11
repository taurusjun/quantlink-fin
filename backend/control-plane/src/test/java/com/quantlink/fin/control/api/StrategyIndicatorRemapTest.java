package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrategyIndicatorRemapTest {
    @Test
    void indicatorIdsAreReadInOrder() {
        List<String> ids = StrategyIndicatorRemap.indicatorIds(
            "{\"indicators\":[\"a\",\" b \",\"\",\"c\"]}");
        assertEquals(List.of("a", "b", "c"), ids);
        assertTrue(StrategyIndicatorRemap.indicatorIds("{}").isEmpty());
        assertTrue(StrategyIndicatorRemap.indicatorIds("not-json").isEmpty());
    }

    @Test
    void forkRemapsOwnedIdsAndDropsForeignOnes() {
        String remapped = StrategyIndicatorRemap.remap(
            "{\"leg1\":\"ag2612\",\"indicators\":[\"src-spread\",\"src-zscore\",\"missing\"]}",
            Map.of("src-spread", "copy-spread", "src-zscore", "copy-zscore"));
        assertTrue(remapped.contains("\"copy-spread\""));
        assertTrue(remapped.contains("\"copy-zscore\""));
        assertTrue(!remapped.contains("src-spread"));
        assertTrue(!remapped.contains("missing"));
        assertTrue(remapped.contains("\"leg1\":\"ag2612\""));
    }

    @Test
    void configWithoutIndicatorsIsUnchanged() {
        String config = "{\"underlying\":\"au2612\"}";
        assertEquals(config, StrategyIndicatorRemap.remap(config, Map.of("a", "b")));
        assertEquals(config, StrategyIndicatorRemap.remap(config, Map.of()));
    }

    @Test
    void invalidConfigIsReturnedUntouched() {
        assertEquals("not-json", StrategyIndicatorRemap.remap("not-json", Map.of("a", "b")));
    }
}
