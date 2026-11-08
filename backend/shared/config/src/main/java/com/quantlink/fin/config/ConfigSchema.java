package com.quantlink.fin.config;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Minimal JSON-Schema-style validator (required/type/enum/range/object). */
public final class ConfigSchema {
    private ConfigSchema() {
    }

    public static Map<String, Object> load(Path path) {
        return ConfigLoader.readMap(path);
    }

    public static void validate(Map<String, Object> values, Map<String, Object> schema) {
        validateNode(values, schema, "");
    }

    @SuppressWarnings("unchecked")
    private static void validateNode(Object value, Map<String, Object> schema, String path) {
        String type = schema.get("type") instanceof String text ? text : null;
        if (value == null) {
            return;
        }
        if ("object".equals(type) || schema.containsKey("properties")) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new ConfigException(path, "expected object");
            }
            List<Object> required = schema.get("required") instanceof List<?> list
                ? (List<Object>) list : List.of();
            for (Object key : required) {
                if (!map.containsKey(String.valueOf(key))) {
                    throw new ConfigException(join(path, String.valueOf(key)), "required");
                }
            }
            Map<String, Object> properties = schema.get("properties") instanceof Map<?, ?> props
                ? (Map<String, Object>) props : Map.of();
            for (Map.Entry<String, Object> entry : properties.entrySet()) {
                if (map.containsKey(entry.getKey())) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> childSchema = (Map<String, Object>) entry.getValue();
                    validateNode(map.get(entry.getKey()), childSchema, join(path, entry.getKey()));
                }
            }
            return;
        }
        if (type != null) {
            switch (type) {
                case "string" -> {
                    if (!(value instanceof String)) throw new ConfigException(path, "expected string");
                }
                case "integer" -> {
                    if (!(value instanceof Number number) || number.doubleValue() != number.longValue()) {
                        throw new ConfigException(path, "expected integer");
                    }
                }
                case "number" -> {
                    if (!(value instanceof Number)) throw new ConfigException(path, "expected number");
                }
                case "boolean" -> {
                    if (!(value instanceof Boolean)) throw new ConfigException(path, "expected boolean");
                }
                case "array" -> {
                    if (!(value instanceof List<?>)) throw new ConfigException(path, "expected array");
                }
                default -> { }
            }
        }
        if (schema.get("enum") instanceof List<?> allowed
            && allowed.stream().noneMatch(item -> item.equals(value))) {
            throw new ConfigException(path, "must be one of " + allowed);
        }
        if (value instanceof Number number) {
            if (schema.get("minimum") instanceof Number minimum
                && number.doubleValue() < minimum.doubleValue()) {
                throw new ConfigException(path, "must be >= " + minimum);
            }
            if (schema.get("maximum") instanceof Number maximum
                && number.doubleValue() > maximum.doubleValue()) {
                throw new ConfigException(path, "must be <= " + maximum);
            }
        }
    }

    private static String join(String prefix, String key) {
        return prefix == null || prefix.isBlank() ? key : prefix + "." + key;
    }
}
