package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AlertSeverityTest {
    @Test
    void classifiesTradingBlockersAsP0() {
        assertEquals("P0", StrategyAlertController.severityFor("local risk snapshot is stale"));
        assertEquals("P0", StrategyAlertController.severityFor("ORDER_REJECTED"));
        assertEquals("P0", StrategyAlertController.severityFor("MARGIN_INSUFFICIENT"));
        assertEquals("P1", StrategyAlertController.severityFor("indicator value stale"));
        assertEquals("P2", StrategyAlertController.severityFor("hello"));
    }
}
