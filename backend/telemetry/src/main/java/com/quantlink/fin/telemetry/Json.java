package com.quantlink.fin.telemetry;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

final class Json {
    private static final DateTimeFormatter TS = DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSSSSS")
        .withZone(ZoneId.of("Asia/Shanghai"));

    private Json() {
    }

    static String object(String... pairs) {
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("pairs must be key/value");
        }
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < pairs.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(str(pairs[i])).append(':').append(pairs[i + 1]);
        }
        return sb.append('}').toString();
    }

    static String str(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    static String num(double value) {
        return Double.isFinite(value) ? Double.toString(value) : "0";
    }

    static String ts(Instant instant) {
        return str(TS.format(instant == null ? Instant.now() : instant));
    }

    static String map(Map<String, String> tags) {
        if (tags == null || tags.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : tags.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(str(entry.getKey())).append(':').append(str(entry.getValue()));
        }
        return sb.append('}').toString();
    }
}
