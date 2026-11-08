package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.telemetry.AsyncTelemetrySink;
import com.quantlink.fin.telemetry.TelemetryEvent;
import com.quantlink.fin.telemetry.TelemetrySink;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Central asynchronous telemetry fan-out plus the latest runner gauges for UI. */
@Service
public class TelemetryService {
    private final TelemetrySink sink;
    private final boolean enabled;
    private final String database;
    private final Map<String, Map<String, Object>> runnerMetrics = new ConcurrentHashMap<>();

    public TelemetryService(TelemetrySink sink,
                            @Value("${qf.telemetry.enabled:true}") boolean enabled,
                            @Value("${qf.clickhouse.db:quantlink_fin}") String database) {
        this.sink = sink;
        this.enabled = enabled;
        this.database = database;
    }

    public void write(TelemetryEvent event) {
        if (enabled) sink.write(event);
    }

    public void runnerMetrics(String strategyId, Map<String, Object> metrics) {
        if (strategyId == null || strategyId.isBlank() || metrics == null) return;
        runnerMetrics.put(strategyId, new LinkedHashMap<>(metrics));
        for (String key : new String[]{
            "tickToDecisionP50Ns", "tickToDecisionP99Ns", "tickToDecisionMaxNs",
            "decisionToOrderP50Ns", "decisionToOrderP99Ns", "decisionToOrderMaxNs",
            "aeronBackpressure", "runnerQueueDepth", "controlPlaneLagMs"
        }) {
            Object value = metrics.get(key);
            if (value instanceof Number number) {
                write(new TelemetryEvent.StrategyMetric(Instant.now(), strategyId,
                    key, number.doubleValue(), Map.of()));
            }
        }
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runtime", runnerMetrics);
        Map<String, Object> clickhouse = new LinkedHashMap<>();
        clickhouse.put("enabled", enabled);
        clickhouse.put("database", database);
        if (sink instanceof AsyncTelemetrySink async) {
            clickhouse.put("written", async.written());
            clickhouse.put("dropped", async.dropped());
            clickhouse.put("queue", async.queueDepth());
        }
        out.put("clickhouse", clickhouse);
        return out;
    }
}
