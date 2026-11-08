package com.quantlink.fin.agent;

import com.quantlink.fin.config.ConfigException;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

public final class AgentConfig {
    public record Instance(
        String id,
        String strategyId,
        String version,
        String command,
        String workDir,
        boolean autostart
    ) {
    }

    public record Ors(
        String orsId,
        String command,
        String workDir,
        boolean autostart,
        String healthFile
    ) {
        public Ors(String orsId, String command, String workDir, boolean autostart) {
            this(orsId, command, workDir, autostart, "");
        }

        public boolean configured() {
            return (command != null && !command.isBlank())
                || (healthFile != null && !healthFile.isBlank());
        }

        public boolean external() {
            return (command == null || command.isBlank())
                && healthFile != null && !healthFile.isBlank();
        }

        public static Ors none() {
            return new Ors("", "", ".", false, "");
        }
    }

    public record Config(
        String host,
        int port,
        String token,
        String controlPlaneUrl,
        String controlPlaneUser,
        String controlPlanePassword,
        int heartbeatSeconds,
        Map<String, Instance> instances,
        Ors ors
    ) {
        public Config(String host, int port, String token, String controlPlaneUrl,
                      String controlPlaneUser, String controlPlanePassword,
                      int heartbeatSeconds, Map<String, Instance> instances) {
            this(host, port, token, controlPlaneUrl, controlPlaneUser,
                controlPlanePassword, heartbeatSeconds, instances, Ors.none());
        }
    }

    public static Config load(Path path) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            properties.load(reader);
        }
        Map<String, Instance> instances = new LinkedHashMap<>();
        String ids = properties.getProperty("instances", "").trim();
        if (!ids.isEmpty()) {
            for (String id : ids.split(",")) {
                String key = id.trim();
                if (key.isEmpty()) {
                    continue;
                }
                String prefix = "instance." + key + ".";
                instances.put(key, new Instance(
                    key,
                    properties.getProperty(prefix + "strategyId", key),
                    properties.getProperty(prefix + "version", "v0.1.0"),
                    require(properties, prefix + "command"),
                    properties.getProperty(prefix + "workDir", "."),
                    Boolean.parseBoolean(properties.getProperty(prefix + "autostart", "false"))
                ));
            }
        }
        Ors ors = new Ors(
            properties.getProperty("ors.id", "").trim(),
            properties.getProperty("ors.command", "").trim(),
            properties.getProperty("ors.workDir", ".").trim(),
            Boolean.parseBoolean(properties.getProperty("ors.autostart", "true")),
            properties.getProperty("ors.healthFile", "").trim()
        );
        int port = Integer.parseInt(properties.getProperty("port", "19100"));
        int heartbeatSeconds = Integer.parseInt(properties.getProperty("heartbeatSeconds", "5"));
        if (port < 1 || port > 65535) {
            throw new ConfigException("port", "must be between 1 and 65535");
        }
        if (heartbeatSeconds < 1) {
            throw new ConfigException("heartbeatSeconds", "must be >= 1");
        }
        return new Config(
            properties.getProperty("host", "127.0.0.1"),
            port,
            properties.getProperty("token", ""),
            properties.getProperty("controlPlaneUrl", ""),
            properties.getProperty("controlPlaneUser", ""),
            properties.getProperty("controlPlanePassword", ""),
            heartbeatSeconds,
            instances,
            ors
        );
    }

    private static String require(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new ConfigException(key, "required");
        }
        return value.trim();
    }
}
