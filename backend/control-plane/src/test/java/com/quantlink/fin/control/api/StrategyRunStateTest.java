package com.quantlink.fin.control.api;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StrategyRunStateTest {
    @Test
    void mapsDeploymentFactsToSingleState() {
        assertEquals("UNDEPLOYED", StrategyCenterController.runState(Map.of()));
        assertEquals("ERROR", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "FAILED")));
        assertEquals("HALTED", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "HALTED")));
        assertEquals("STARTING", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "UNKNOWN", "desired_state", "RUNNING")));
        assertEquals("ACTIVE", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "RUNNING")));
        assertEquals("INACTIVE", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "STOPPED", "deployment_status", "BOUND")));
        assertEquals("STOPPED", StrategyCenterController.runState(Map.of(
            "deployment_id", 1, "actual_state", "STOPPED")));
    }
}
