package com.quantlink.fin.control.telemetry;
import java.util.LinkedHashMap;

import com.quantlink.fin.telemetry.AlertEngine;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/telemetry")
public class TelemetryController {
    public record MetricRequest(String name, double value) {
    }

    public record BroadcastRequest(String type, String message) {
    }

    public record RunnerMetrics(String strategyId, String orsId, Map<String, Object> metrics) {
    }

    private final AlertService alerts;
    private final TelemetryBroadcaster broadcaster;
    private final TelemetryService telemetry;

    public TelemetryController(AlertService alerts, TelemetryBroadcaster broadcaster,
                               TelemetryService telemetry) {
        this.alerts = alerts;
        this.broadcaster = broadcaster;
        this.telemetry = telemetry;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>(alerts.status());
        out.putAll(telemetry.status());
        return out;
    }

    @PostMapping("/runner")
    public Map<String, Object> runner(@RequestBody RunnerMetrics request) {
        telemetry.runnerMetrics(request.strategyId(), request.metrics());
        return Map.of("accepted", true, "strategyId", request.strategyId());
    }

    @PostMapping("/metrics")
    public Map<String, Object> metric(@RequestBody MetricRequest request) {
        AlertEngine.Alert alert = alerts.onMetric(request.name(), request.value());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", request.name());
        out.put("value", request.value());
        out.put("state", alerts.status().get("states"));
        out.put("alert", alert);
        return out;
    }

    @PostMapping("/broadcast")
    public Map<String, Object> broadcast(@RequestBody BroadcastRequest request) {
        broadcaster.broadcast("{\"type\":\"" + request.type() + "\",\"message\":\""
            + request.message().replace("\"", "\\\"") + "\"}");
        return Map.of("broadcast", true, "sessions", broadcaster.sessions());
    }
}
