package com.quantlink.fin.runner;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskReportTest {
    @Test
    void reportsLimitUsedRemainingAndUtilization() {
        Map<String, Object> snapshot = Map.of(
            "accountLimits", Map.of(
                "max_open_orders", 100,
                "max_traded_qty", 5000,
                "max_gross_position", 200,
                "max_notional", 0),
            "accountOpenOrders", 50,
            "accountTradedQty", 1000,
            "accountGrossPosition", 50);
        Map<String, Object> report = AeronOrderGateway.buildRiskReport(
            "S", "A", snapshot, Instant.parse("2026-11-11T12:00:00Z"));

        assertEquals("S", report.get("strategyId"));
        assertEquals("A", report.get("accountId"));
        assertEquals(0.5, (Double) report.get("utilization"), 1e-9);
        @SuppressWarnings("unchecked")
        Map<String, Object> remaining = (Map<String, Object>) report.get("remaining");
        assertEquals(50.0, remaining.get("openOrders"));
        assertEquals(4000.0, remaining.get("tradedQty"));
        assertEquals(150.0, remaining.get("grossPosition"));
    }

    @Test
    void noAccountLimitsProducesNoReport() {
        assertTrue(AeronOrderGateway.buildRiskReport(
            "S", "A", Map.of("accountOpenOrders", 1), Instant.now()).isEmpty());
        assertTrue(AeronOrderGateway.buildRiskReport("S", "A", Map.of(
            "accountLimits", Map.of("max_open_orders", 0, "max_gross_position", 0)),
            Instant.now()).isEmpty());
    }
}
