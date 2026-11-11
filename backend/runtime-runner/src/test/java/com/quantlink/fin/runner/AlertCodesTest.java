package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AlertCodesTest {
    @Test
    void dynamicAgeDoesNotChangeTheCode() {
        String first = AlertCodes.of(
            "local risk snapshot is stale; loaded=true ageMs=24146 maxAgeMs=15000");
        String second = AlertCodes.of(
            "local risk snapshot is stale; loaded=true ageMs=153989 maxAgeMs=15000");
        assertEquals(first, second);
        assertEquals("local risk snapshot is stale", first);
    }

    @Test
    void numbersInTheHeadAreNormalised() {
        assertEquals("order qty exceeds MAX_SIZE: #",
            AlertCodes.of("order qty exceeds MAX_SIZE: 12"));
        assertEquals("INACTIVE strategy trigger",
            AlertCodes.of("INACTIVE strategy trigger"));
    }

    @Test
    void differentFailuresKeepDifferentCodes() {
        assertNotEquals(AlertCodes.of("local risk snapshot is stale; ageMs=1"),
            AlertCodes.of("agent PnL is not available yet"));
        assertEquals("", AlertCodes.of(null));
    }
}
