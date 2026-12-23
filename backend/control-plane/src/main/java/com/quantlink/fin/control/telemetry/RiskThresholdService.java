package com.quantlink.fin.control.telemetry;

import com.quantlink.fin.control.mapper.RiskThresholdMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.WsJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Evaluates the configurable per-window order/cancel/duplicate/trade count
 * thresholds. A rule fires (writes a system alert and broadcasts a
 * {@code risk-threshold} event) when the count in the window reaches the
 * threshold; it only warns, it never blocks orders.
 */
@Service
public class RiskThresholdService {
    private static final Logger log = LoggerFactory.getLogger(RiskThresholdService.class);

    public static final String ORDER_COUNT = "ORDER_COUNT";
    public static final String CANCEL_COUNT = "CANCEL_COUNT";
    public static final String DUPLICATE_ORDER_COUNT = "DUPLICATE_ORDER_COUNT";
    public static final String TRADE_COUNT = "TRADE_COUNT";

    private static final Map<String, String> LABELS = Map.of(
        ORDER_COUNT, "报单笔数",
        CANCEL_COUNT, "撤单笔数",
        DUPLICATE_ORDER_COUNT, "重复报单笔数",
        TRADE_COUNT, "成交笔数");

    public record Update(int threshold, int windowSeconds, boolean enabled) {
    }

    private final RiskThresholdMapper mapper;
    private final SystemAlertMapper systemAlerts;
    private final MarketDataBroadcaster broadcaster;
    private final Set<String> firing = ConcurrentHashMap.newKeySet();

    public RiskThresholdService(RiskThresholdMapper mapper,
                                SystemAlertMapper systemAlerts,
                                MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
        this.systemAlerts = systemAlerts;
        this.broadcaster = broadcaster;
    }

    @Scheduled(fixedDelay = 2000)
    public synchronized void evaluate() {
        List<Map<String, Object>> rows;
        try {
            rows = mapper.list();
        } catch (RuntimeException ex) {
            log.warn("[risk-threshold] list failed: {}", ex.getMessage());
            return;
        }
        for (Map<String, Object> row : rows) {
            evaluateRow(row);
        }
    }

    private void evaluateRow(Map<String, Object> row) {
        String metric = String.valueOf(row.get("metric"));
        int threshold = num(row.get("threshold"));
        int windowSeconds = num(row.get("window_seconds"));
        boolean enabled = Boolean.TRUE.equals(row.get("enabled"));
        String severity = row.get("severity") == null ? "P1" : String.valueOf(row.get("severity"));
        String label = label(metric);
        int count = countFor(metric, windowSeconds);
        boolean hit = enabled && threshold > 0 && count >= threshold;
        boolean was = firing.contains(metric);
        if (hit == was) return;

        String message = hit
            ? label + "预警：窗口 " + windowSeconds + " 秒内 " + count + " 笔 ≥ 阈值 " + threshold + " 笔"
            : label + "预警解除：窗口 " + windowSeconds + " 秒内 " + count + " 笔 < 阈值 " + threshold + " 笔";
        String alertName = "risk-threshold-" + metric.toLowerCase(Locale.ROOT);
        try {
            if (hit) {
                firing.add(metric);
                systemAlerts.raise(alertName, severity, message, count, "/runbooks/system-alerts");
            } else {
                firing.remove(metric);
                systemAlerts.resolve(alertName);
            }
        } catch (RuntimeException ex) {
            log.error("[risk-threshold] persist failed for {}", metric, ex);
        }
        broadcaster.broadcast(WsJson.event("risk-threshold", WsJson.fields(
            "metric", metric, "label", label, "count", count, "threshold", threshold,
            "windowSeconds", windowSeconds, "state", hit ? "FIRING" : "OK",
            "message", message, "at", System.currentTimeMillis())));
    }

    public synchronized List<Map<String, Object>> status() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.list()) {
            out.add(statusRow(row));
        }
        return out;
    }

    public synchronized Map<String, Object> update(String metric, Update request) {
        String key = metric == null ? "" : metric.toUpperCase(Locale.ROOT);
        if (!LABELS.containsKey(key)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown metric: " + metric);
        }
        if (request == null || request.threshold() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "threshold must be >= 0");
        }
        if (request.windowSeconds() < 1 || request.windowSeconds() > 604_800) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "windowSeconds must be between 1 and 604800");
        }
        mapper.update(key, request.threshold(), request.windowSeconds(), request.enabled());
        Map<String, Object> row = mapper.find(key);
        evaluateRow(row);
        return statusRow(row);
    }

    private Map<String, Object> statusRow(Map<String, Object> row) {
        String metric = String.valueOf(row.get("metric"));
        int threshold = num(row.get("threshold"));
        int windowSeconds = num(row.get("window_seconds"));
        int count = countFor(metric, windowSeconds);
        boolean enabled = Boolean.TRUE.equals(row.get("enabled"));
        boolean hit = enabled && threshold > 0 && count >= threshold;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("label", label(metric));
        out.put("threshold", threshold);
        out.put("windowSeconds", windowSeconds);
        out.put("enabled", enabled);
        out.put("severity", row.get("severity"));
        out.put("count", count);
        out.put("breached", hit);
        out.put("updatedAt", row.get("updated_at"));
        return out;
    }

    private int countFor(String metric, int windowSeconds) {
        return switch (metric) {
            case ORDER_COUNT -> mapper.countOrders(windowSeconds);
            case CANCEL_COUNT -> mapper.countCancels(windowSeconds);
            case DUPLICATE_ORDER_COUNT -> mapper.countEvents(metric, windowSeconds);
            case TRADE_COUNT -> mapper.countTrades(windowSeconds);
            default -> 0;
        };
    }

    private static String label(String metric) {
        return LABELS.getOrDefault(metric, metric);
    }

    private static int num(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
