package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.telemetry.AlertEngine;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class AlertService {
    private final AlertEngine engine;
    private final TelemetryBroadcaster broadcaster;

    public AlertService(TelemetryBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
        this.engine = new AlertEngine()
            .add(new AlertEngine.Rule("latency-p99-ms", 100, 3, 2, true))
            .add(new AlertEngine.Rule("queue-depth", 10_000, 3, 2, true))
            .add(new AlertEngine.Rule("aeron-backpressure", 1, 3, 2, true))
            .add(new AlertEngine.Rule("available-funds", 10_000, 2, 2, false))
            .add(new AlertEngine.Rule("gateway-last-tick-age-ms", 5_000, 3, 2, true));
    }

    public AlertEngine.Alert onMetric(String name, double value) {
        AlertEngine.Alert alert = engine.onMetric(name, value, Instant.now());
        if (alert != null && alert.changed()) {
            broadcaster.broadcast("{\"type\":\"alert\",\"name\":\"" + alert.name()
                + "\",\"state\":\"" + alert.state() + "\",\"value\":" + alert.value()
                + ",\"message\":\"" + alert.message().replace("\"", "\\\"") + "\"}");
        }
        return alert;
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessions", broadcaster.sessions());
        out.put("states", Map.of(
            "latency-p99-ms", engine.state("latency-p99-ms"),
            "queue-depth", engine.state("queue-depth"),
            "aeron-backpressure", engine.state("aeron-backpressure"),
            "available-funds", engine.state("available-funds"),
            "gateway-last-tick-age-ms", engine.state("gateway-last-tick-age-ms")
        ));
        return out;
    }
}
