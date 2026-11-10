package com.quantlink.fin.control.market;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes WebSocket events. Hand-concatenated JSON is forbidden by the
 * java-code-review rules: it cannot escape user input and drifts from the
 * front-end contract.
 */
public final class WsJson {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WsJson() {
    }

    public static String event(String type, Map<String, Object> fields) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        if (fields != null) event.putAll(fields);
        try {
            return MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("cannot serialize ws event " + type, ex);
        }
    }

    public static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            out.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return out;
    }
}
