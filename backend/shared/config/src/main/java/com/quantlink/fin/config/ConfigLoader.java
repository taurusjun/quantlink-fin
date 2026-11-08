package com.quantlink.fin.config;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * YAML config loader with profile overlay, QF_* environment overrides,
 * secret-file resolution and JSON-style schema validation.
 *
 * <p>Environment override convention: {@code QF_SECTION__KEY=value} maps to
 * {@code section.key}. Flat existing service env vars (QF_PG_URL etc.) are not
 * treated as YAML overrides unless they use the double-underscore form.
 */
public final class ConfigLoader {
    private ConfigLoader() {
    }

    public static ConfigDocument load(Path path) {
        return load(path, profileFromEnv(), System.getenv());
    }

    public static ConfigDocument load(Path path, String profile, Map<String, String> environment) {
        if (path == null || !Files.isRegularFile(path)) {
            throw new ConfigException("config", "file not found: " + path);
        }
        String effectiveProfile = profile == null || profile.isBlank() ? "dev" : profile.trim();
        Map<String, Object> values = readMap(path);
        Path profileFile = profileFile(path, effectiveProfile);
        if (Files.isRegularFile(profileFile)) {
            values = merge(values, readMap(profileFile));
        }
        applyEnvironment(values, environment);
        Set<String> secrets = new LinkedHashSet<>();
        resolveSecrets(values, "", secrets, environment);
        return new ConfigDocument(values, secrets, effectiveProfile);
    }

    public static Map<String, Object> readMap(Path path) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Yaml yaml = new Yaml(new SafeConstructor(options));
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Object value = yaml.load(reader);
            if (value == null) {
                return new LinkedHashMap<>();
            }
            if (!(value instanceof Map<?, ?> map)) {
                throw new ConfigException("config", "root must be an object: " + path);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) map;
            return ConfigDocument.deepCopyMap(result);
        } catch (IOException ex) {
            throw new ConfigException("config", "cannot read " + path, ex);
        } catch (ConfigException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ConfigException("config", "invalid YAML in " + path + ": " + ex.getMessage(), ex);
        }
    }

    public static void validate(ConfigDocument document, Path schemaPath) {
        ConfigSchema.validate(document.asMap(), ConfigSchema.load(schemaPath));
    }

    private static String profileFromEnv() {
        String profile = System.getenv("QF_PROFILE");
        return profile == null || profile.isBlank() ? "dev" : profile.trim();
    }

    private static Path profileFile(Path base, String profile) {
        String name = base.getFileName().toString();
        String profileName;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            profileName = name.substring(0, dot) + "-" + profile + name.substring(dot);
        } else {
            profileName = name + "-" + profile;
        }
        return base.resolveSibling(profileName);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> overlay) {
        Map<String, Object> out = ConfigDocument.deepCopyMap(base);
        for (Map.Entry<String, Object> entry : overlay.entrySet()) {
            Object value = entry.getValue();
            Object existing = out.get(entry.getKey());
            if (value instanceof Map<?, ?> map && existing instanceof Map<?, ?> existingMap) {
                out.put(entry.getKey(), merge((Map<String, Object>) existingMap,
                    (Map<String, Object>) map));
            } else {
                out.put(entry.getKey(), value);
            }
        }
        return out;
    }

    private static void applyEnvironment(Map<String, Object> values, Map<String, String> environment) {
        if (environment == null) return;
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("QF_") || !key.contains("__")) continue;
            String path = key.substring(3).replace("__", ".").toLowerCase();
            if (path.isBlank()) continue;
            set(values, path, entry.getValue());
        }
    }

    @SuppressWarnings("unchecked")
    private static void set(Map<String, Object> values, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> current = values;
        for (int i = 0; i < parts.length - 1; i++) {
            Object child = current.get(parts[i]);
            if (!(child instanceof Map<?, ?> map)) {
                Map<String, Object> created = new LinkedHashMap<>();
                current.put(parts[i], created);
                current = created;
            } else {
                current = (Map<String, Object>) map;
            }
        }
        current.put(parts[parts.length - 1], value);
    }

    @SuppressWarnings("unchecked")
    private static void resolveSecrets(Map<String, Object> values, String prefix,
                                       Set<String> secrets, Map<String, String> environment) {
        for (Map.Entry<String, Object> entry : new LinkedHashMap<>(values).entrySet()) {
            String path = prefix.isBlank() ? entry.getKey() : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> map) {
                resolveSecrets((Map<String, Object>) map, path, secrets, environment);
            } else if (value instanceof String text && isSecretReference(text)) {
                String file = text.substring(text.indexOf(':') + 1);
                if (file.startsWith("//")) file = file.substring(2);
                Path secretPath = Path.of(file);
                try {
                    values.put(entry.getKey(),
                        Files.readString(secretPath, StandardCharsets.UTF_8).trim());
                    secrets.add(path);
                } catch (IOException ex) {
                    throw new ConfigException(path, "cannot read secret file " + secretPath, ex);
                }
            }
        }
    }

    private static boolean isSecretReference(String value) {
        return value.startsWith("secret-file:") || value.startsWith("secret://");
    }
}
