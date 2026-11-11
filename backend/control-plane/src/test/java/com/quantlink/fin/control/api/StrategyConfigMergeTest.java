package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrategyConfigMergeTest {
    @Test
    void partialPatchKeepsTheRestOfTheConfig() {
        String merged = StrategyConfigMerge.merge(
            "{\"underlying\":\"au2612\",\"strike\":920,\"call\":true}", "{\"optionId\":\"au2612C920\"}");
        assertTrue(merged.contains("\"optionId\":\"au2612C920\""));
        assertTrue(merged.contains("\"strike\":920"));
        assertTrue(merged.contains("\"underlying\":\"au2612\""));
    }

    @Test
    void patchWinsOnConflict() {
        String merged = StrategyConfigMerge.merge("{\"strike\":900}", "{\"strike\":920}");
        assertEquals(920, Integer.parseInt(merged.replaceAll(".*\"strike\":(\\d+).*", "$1")));
    }

    @Test
    void invalidPatchIsRejected() {
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigMerge.merge("{}", "[1,2,3]"));
        assertThrows(IllegalArgumentException.class,
            () -> StrategyConfigMerge.merge("{}", "not-json"));
    }
}
