package com.quantlink.logging;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.logstash.logback.argument.StructuredArgument;
import net.logstash.logback.argument.StructuredArguments;

/** Small helpers that keep event fields consistent across Java services. */
public final class QuantLinkLog {
    private QuantLinkLog() {
    }

    public static StructuredArgument event(String event) {
        return event(event, Map.of());
    }

    /** Adds shared non-order fields; message stays in the SLF4J message. */
    public static StructuredArgument event(String event, Map<String, ?> fields) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("event", event);
        envelope.put("type", typeOf(event));
        envelope.putAll(sanitize(fields));
        return StructuredArguments.entries(envelope);
    }

    static Map<String, Object> sanitize(Map<String, ?> fields) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (fields == null) return clean;
        for (Map.Entry<String, ?> entry : fields.entrySet()) {
            if (entry.getKey() == null) continue;
            clean.put(entry.getKey(), isSensitive(entry.getKey()) ? "***" : entry.getValue());
        }
        return clean;
    }

    private static boolean isSensitive(String key) {
        final String name = key.toLowerCase(Locale.ROOT);
        return name.contains("password") || name.contains("auth_code")
            || name.contains("app_id") || name.contains("secret")
            || name.contains("token");
    }

    /** Visible for tests: the classification rules are part of the contract. */
    static String typeOfForTest(String event) {
        return typeOf(event);
    }

    private static String typeOf(String event) {
        // 按点分段判定：组件名（如 fasttrade）里可能含有 "trade"，不能拿整串做 contains。
        final String[] segments = event.split("\\.");
        for (String segment : segments) {
            if (segment.equals("order") || segment.equals("trade") || segment.equals("fill")) {
                return "order";
            }
        }
        for (String segment : segments) {
            if (segment.equals("md") || segment.equals("market")
                || segment.equals("marketdata") || segment.equals("market_data")) {
                return "market_data";
            }
        }
        for (String segment : segments) {
            if (segment.equals("rms")) {
                return "rms";
            }
        }
        for (String segment : segments) {
            if (segment.equals("transport") || segment.contains("aeron")
                || segment.contains("frame") || segment.contains("backpressure")) {
                return "transport";
            }
        }
        for (String segment : segments) {
            if (segment.contains("account")) {
                return "account";
            }
        }
        for (String segment : segments) {
            if (segment.contains("session") || segment.contains("login")
                || segment.startsWith("start")) {
                return "session";
            }
        }
        for (String segment : segments) {
            if (segment.contains("query") || segment.contains("position")) {
                return "account";
            }
        }
        // 兼容历史事件名（不含点分段语义时）
        if (event.contains("aeron") || event.contains("backpressure") || event.contains("frame")) {
            return "transport";
        }
        if (event.contains("account")) {
            return "account";
        }
        return "system";
    }
}
