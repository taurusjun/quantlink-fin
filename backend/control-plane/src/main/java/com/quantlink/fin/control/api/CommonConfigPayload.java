package com.quantlink.fin.control.api;

import java.util.LinkedHashMap;
import java.util.Map;

/** Converts API body into mapper row values. */
public final class CommonConfigPayload {
    private CommonConfigPayload() {
    }

    static Map<String, Object> fromBody(String strategyId, Map<String, Object> body) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", strategyId);
        row.put("size", integer(body, "size", 1));
        row.put("maxSize", integer(body, "maxSize", 16));
        row.put("bidSize", integer(body, "bidSize", 4));
        row.put("askSize", integer(body, "askSize", 4));
        row.put("bidMaxSize", integer(body, "bidMaxSize", 32));
        row.put("askMaxSize", integer(body, "askMaxSize", 32));
        row.put("maxQuoteLevel", integer(body, "maxQuoteLevel", 3));
        row.put("supportingOrders", integer(body, "supportingOrders", 2));
        row.put("maxOrders", integer(body, "maxOrders", 2));
        row.put("maxTradedQty", integer(body, "maxTradedQty", 0));
        row.put("crossValue", number(body, "crossValue", 3));
        row.put("slopTicks", number(body, "slopTicks", 0.5));
        row.put("maxOpenOrders", integer(body, "maxOpenOrders", 2));
        row.put("maxLoss", number(body, "maxLoss", 0));
        row.put("upnlLoss", number(body, "upnlLoss", 0));
        row.put("stopLoss", number(body, "stopLoss", 0));
        row.put("closeoutBeforeEndMinutes", integer(body, "closeoutBeforeEndMinutes", 3));
        row.put("aggressiveBeforeEndMinutes", integer(body, "aggressiveBeforeEndMinutes", 1));
        row.put("advancedJson", toJson(body.get("advanced")));
        return row;
    }

    static int integer(Map<String, Object> body, String key, int fallback) {
        Object value = body.get(key);
        if (value instanceof Number n) return n.intValue();
        try {
            return value == null || String.valueOf(value).isBlank() ? fallback
                : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static double number(Map<String, Object> body, String key, double fallback) {
        Object value = body.get(key);
        if (value instanceof Number n) return n.doubleValue();
        try {
            return value == null || String.valueOf(value).isBlank() ? fallback
                : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static String time(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    public static String toJson(Object value) {
        if (!(value instanceof Map<?, ?> map) || map.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(entry.getKey()).append('"').append(':');
            Object item = entry.getValue();
            if (item == null) {
                sb.append("null");
            } else if (item instanceof Number || item instanceof Boolean) {
                sb.append(item);
            } else {
                sb.append('"').append(item).append('"');
            }
        }
        return sb.append('}').toString();
    }
}
