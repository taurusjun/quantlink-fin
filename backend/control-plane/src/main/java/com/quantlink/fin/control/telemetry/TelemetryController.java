package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.control.market.WsJson;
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
        Map<String, Object> metrics = request.metrics() == null ? Map.of() : request.metrics();
        alerts.onMetric("latency-p99-ms", number(metrics.get("tickToDecisionP99Ns")) / 1_000_000.0);
        alerts.onMetric("queue-depth", number(metrics.get("runnerQueueDepth")));
        alerts.onMetric("aeron-backpressure", number(metrics.get("aeronBackpressure")));
        return Map.of("accepted", true, "strategyId", request.strategyId());
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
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
        broadcaster.broadcast(WsJson.event(request.type(), WsJson.fields(
            "message", request.message())));
        return Map.of("broadcast", true, "sessions", broadcaster.sessions());
    }
}
