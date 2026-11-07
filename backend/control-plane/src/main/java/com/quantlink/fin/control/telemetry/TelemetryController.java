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

    private final AlertService alerts;
    private final TelemetryBroadcaster broadcaster;

    public TelemetryController(AlertService alerts, TelemetryBroadcaster broadcaster) {
        this.alerts = alerts;
        this.broadcaster = broadcaster;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return alerts.status();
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
