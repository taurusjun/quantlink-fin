package com.quantlink.fin.control.telemetry;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.market.WsJson;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.telemetry.AlertEngine;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class AlertService {
    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private record Meta(String severity, String runbook) {
    }

    private static final java.util.Map<String, Meta> META = java.util.Map.of(
        "latency-p99-ms", new Meta("P1", "/runbooks/system-alerts#latency"),
        "queue-depth", new Meta("P1", "/runbooks/system-alerts#queue"),
        "available-funds", new Meta("P0", "/runbooks/system-alerts#funds"),
        "gateway-last-tick-age-ms", new Meta("P1", "/runbooks/system-alerts#tick"),
        "aeron-backpressure", new Meta("P1", "/runbooks/system-alerts#backpressure")
    );

    private final AlertEngine engine;
    private final TelemetryBroadcaster broadcaster;
    private final SystemAlertMapper systemAlerts;

    public AlertService(TelemetryBroadcaster broadcaster, SystemAlertMapper systemAlerts) {
        this.broadcaster = broadcaster;
        this.systemAlerts = systemAlerts;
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
            Meta meta = META.getOrDefault(alert.name(), new Meta("P2", "/runbooks/system-alerts"));
            try {
                if (alert.state() == AlertEngine.State.FIRING) {
                    systemAlerts.raise(alert.name(), meta.severity(), alert.message(),
                        alert.value(), meta.runbook());
                } else {
                    systemAlerts.resolve(alert.name());
                }
            } catch (RuntimeException ex) {
                log.error("[alert] persist failed", QuantLinkLog.event("fin.control.system.alert_service"), ex);
            }
            broadcaster.broadcast(WsJson.event("alert", WsJson.fields(
                "name", alert.name(), "state", alert.state(),
                "value", alert.value(), "message", alert.message())));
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
