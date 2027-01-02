package com.quantlink.fin.control.api;

import com.quantlink.fin.config.DeployEnvironment;
import com.quantlink.fin.control.mapper.ExecutionMapper;
import com.quantlink.fin.control.market.MarketDataService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Truthful runtime status for the shell: environment, control plane, ORS and market age. */
@RestController
@RequestMapping("/api/v1/system")
public class SystemStatusController {
    private final ExecutionMapper execution;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final MarketDataService marketData;
    private final String environment;
    private final String simVenueHealthFile;

    public SystemStatusController(ExecutionMapper execution, MarketDataService marketData,
                                  @Value("${qf.environment:SHADOW}") String environment,
                                  @Value("${qf.sim.venue.health-file:${QF_DATA_ROOT}/sim-venue-simvenue/health.json}")
                                  String simVenueHealthFile) {
        this.execution = execution;
        this.marketData = marketData;
        this.environment = environment == null ? "SHADOW" : environment;
        this.simVenueHealthFile = simVenueHealthFile == null ? "" : simVenueHealthFile;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        List<Map<String, Object>> agents = execution.listAgents();
        List<Map<String, Object>> ors = execution.listOrsInstances();
        long now = System.currentTimeMillis();
        for (Map<String, Object> row : ors) {
            row.put("online", "RUNNING".equalsIgnoreCase(String.valueOf(row.get("status"))));
            Object heartbeat = row.get("last_heartbeat");
            if (heartbeat instanceof java.sql.Timestamp ts) {
                row.put("lastHeartbeatAgeMs", Math.max(0, now - ts.getTime()));
            }
        }
        long age = marketData.latestAgeMs();
        if (age < 0) age = Long.MAX_VALUE;
        boolean marketFresh = age < 5000;
        boolean orsRunning = ors.stream().anyMatch(row -> "RUNNING".equals(String.valueOf(row.get("status"))));
        boolean agentOnline = agents.stream().anyMatch(row -> "ONLINE".equals(String.valueOf(row.get("status"))));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("environment", environment.toUpperCase());
        out.put("deployEnv", DeployEnvironment.current().id());
        out.put("controlPlane", "UP");
        out.put("agentOnline", agentOnline);
        out.put("orsRunning", orsRunning);
        out.put("marketFresh", marketFresh);
        out.put("marketAgeMs", age == Long.MAX_VALUE ? -1 : age);
        out.put("agents", agents);
        out.put("ors", ors);
        out.put("simVenue", readSimVenueHealth());
        out.put("serverTime", System.currentTimeMillis());
        return out;
    }

    private Map<String, Object> readSimVenueHealth() {
        if (simVenueHealthFile.isBlank()) return null;
        try {
            Path path = Path.of(simVenueHealthFile);
            if (!Files.isRegularFile(path)) return null;
            return JSON.readValue(Files.readString(path), Map.class);
        } catch (Exception ex) {
            return Map.of("error", ex.getMessage() == null ? "read failed" : ex.getMessage());
        }
    }
}
