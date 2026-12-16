package com.quantlink.fin.runner;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class IndicatorGateCacheTest {
    private static final long MAX_AGE = 15_000;

    @Test
    void unknownVerdictRejectsOpen() {
        IndicatorGateCache cache = new IndicatorGateCache();
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> cache.requireOpenAllowed(1_000, MAX_AGE));
        assertTrue(ex.getMessage().contains("not loaded"));
    }

    @Test
    void freshAllowedVerdictPermitsOpen() {
        IndicatorGateCache cache = new IndicatorGateCache();
        cache.update(Map.of("allowed", true), 1_000);
        assertDoesNotThrow(() -> cache.requireOpenAllowed(1_000 + MAX_AGE, MAX_AGE));
    }

    @Test
    void refusedVerdictCarriesTheReason() {
        IndicatorGateCache cache = new IndicatorGateCache();
        cache.update(Map.of("allowed", false, "reason", "IV_BAND_MISSING"), 1_000);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> cache.requireOpenAllowed(1_500, MAX_AGE));
        assertTrue(ex.getMessage().contains("IV_BAND_MISSING"));
    }

    @Test
    void staleVerdictRejectsOpenEvenWhenItAllowed() {
        IndicatorGateCache cache = new IndicatorGateCache();
        cache.update(Map.of("allowed", true), 1_000);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> cache.requireOpenAllowed(1_001 + MAX_AGE, MAX_AGE));
        assertTrue(ex.getMessage().contains("stale"));
    }

    @Test
    void malformedResponseIsTreatedAsRefused() {
        IndicatorGateCache cache = new IndicatorGateCache();
        cache.update(Map.of("allowed", "yes"), 1_000);
        assertThrows(IllegalStateException.class, () -> cache.requireOpenAllowed(1_000, MAX_AGE));
        cache.update(null, 2_000);
        assertThrows(IllegalStateException.class, () -> cache.requireOpenAllowed(2_000, MAX_AGE));
    }
}
