package com.quantlink.fin.config;

/** Configuration failure with an explicit logical field path. */
public class ConfigException extends RuntimeException {
    private final String path;

    public ConfigException(String path, String message) {
        super(path == null || path.isBlank() ? message : path + ": " + message);
        this.path = path == null ? "" : path;
    }

    public ConfigException(String path, String message, Throwable cause) {
        super(path == null || path.isBlank() ? message : path + ": " + message, cause);
        this.path = path == null ? "" : path;
    }

    public String path() {
        return path;
    }
}
