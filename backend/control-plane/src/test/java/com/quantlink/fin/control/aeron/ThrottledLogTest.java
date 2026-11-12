package com.quantlink.fin.control.aeron;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThrottledLogTest {
    @Test
    void allowsOncePerInterval() throws Exception {
        ThrottledLog log = new ThrottledLog(50);
        assertTrue(log.allow());
        assertFalse(log.allow());
        Thread.sleep(60);
        assertTrue(log.allow());
    }
}
