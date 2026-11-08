package com.quantlink.fin.config;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable configuration tree with typed access and secret-aware redaction. */
public final class ConfigDocument {
    private final Map<String, Object> values;
    private final Set<String> secretPaths;
    private final String profile;

    public ConfigDocument(Map<String, Object> values, Set<String> secretPaths, String profile) {
        this.values = deepCopyMap(values);
        this.secretPaths = Set.copyOf(secretPaths);
        this.profile = profile;
    }

    public String profile() {
        return profile;
    }

    public Set<String> secretPaths() {
        return secretPaths;
    }

    public boolean contains(String path) {
        return get(path) != null;
    }

    public Object get(String path) {
        if (path == null || path.isBlank()) return values;
        Object current = values;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) return null;
            current = map.get(part);
        }
        return current;
    }

    public String getString(String path, String fallback) {
        Object value = get(path);
        return value == null ? fallback : String.valueOf(value);
    }

    public String requireString(String path) {
        Object value = get(path);
        if (value == null || String.valueOf(value).isBlank()) {
            throw new ConfigException(path, "required");
        }
        return String.valueOf(value);
    }

    public int getInt(String path, int fallback) {
        Object value = get(path);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new ConfigException(path, "expected integer, got " + value);
        }
    }

    public long getLong(String path, long fallback) {
        Object value = get(path);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new ConfigException(path, "expected long, got " + value);
        }
    }

    public double getDouble(String path, double fallback) {
        Object value = get(path);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new ConfigException(path, "expected number, got " + value);
        }
    }

    public boolean getBoolean(String path, boolean fallback) {
        Object value = get(path);
        if (value == null) return fallback;
        if (value instanceof Boolean bool) return bool;
        return Boolean.parseBoolean(String.valueOf(value));
    }

    @SuppressWarnings("unchecked")
    public List<Object> getList(String path) {
        Object value = get(path);
        if (value == null) return List.of();
        if (value instanceof List<?> list) return (List<Object>) list;
        throw new ConfigException(path, "expected list");
    }

    /** Secret-aware copy; secret and key/password-like fields are masked. */
    public ConfigDocument redacted() {
        return new ConfigDocument(redactMap(values, ""), secretPaths, profile);
    }

    public String toRedactedYaml() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        return new Yaml(options).dump(redacted().values);
    }

    public Map<String, Object> asMap() {
        return deepCopyMap(values);
    }

    private Map<String, Object> redactMap(Map<String, Object> source, String prefix) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String path = prefix.isBlank() ? entry.getKey() : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (isSecret(path, entry.getKey())) {
                out.put(entry.getKey(), "***");
            } else if (value instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) map;
                out.put(entry.getKey(), redactMap(child, path));
            } else if (value instanceof List<?> list) {
                out.put(entry.getKey(), redactList(list, path));
            } else {
                out.put(entry.getKey(), value);
            }
        }
        return out;
    }

    private List<Object> redactList(List<?> list, String path) {
        List<Object> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) map;
                out.add(redactMap(child, path));
            } else {
                out.add(item);
            }
        }
        return out;
    }

    private boolean isSecret(String path, String key) {
        if (secretPaths.contains(path)) return true;
        String lower = key == null ? "" : key.toLowerCase();
        return lower.contains("password") || lower.contains("secret") || lower.contains("token")
            || lower.endsWith("key") || lower.contains("authcode");
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> deepCopyMap(Map<String, Object> source) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (source == null) return out;
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> map) {
                out.put(entry.getKey(), deepCopyMap((Map<String, Object>) map));
            } else if (value instanceof List<?> list) {
                List<Object> copy = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> child) {
                        copy.add(deepCopyMap((Map<String, Object>) child));
                    } else {
                        copy.add(item);
                    }
                }
                out.put(entry.getKey(), copy);
            } else {
                out.put(entry.getKey(), value);
            }
        }
        return out;
    }
}
