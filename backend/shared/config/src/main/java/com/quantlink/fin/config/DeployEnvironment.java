package com.quantlink.fin.config;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deployment namespace identity and root layout.
 *
 * <p>This is distinct from {@code QF_ENVIRONMENT}, which describes trading
 * semantics. Services and scripts must fail closed when this identity is
 * missing or inconsistent with their databases or file roots.</p>
 */
public final class DeployEnvironment {
    public static final String ENV_VAR = "QF_DEPLOY_ENV";
    private static final Set<String> RUNTIME_ENVS = Set.of("shadow", "prod");
    private static final Set<String> PRODUCTION_BASES = Set.of(
        "/etc/quantlink-fin",
        "/var/lib/quantlink-fin",
        "/var/log/quantlink-fin",
        "/opt/quantlink-fin",
        "/var/backups/quantlink-fin"
    );

    private final String id;
    private final Path configRoot;
    private final Path dataRoot;
    private final Path logRoot;
    private final Path optRoot;
    private final Path backupRoot;

    private DeployEnvironment(String id, Path configRoot, Path dataRoot, Path logRoot,
                              Path optRoot, Path backupRoot) {
        this.id = id;
        this.configRoot = configRoot;
        this.dataRoot = dataRoot;
        this.logRoot = logRoot;
        this.optRoot = optRoot;
        this.backupRoot = backupRoot;
    }

    public static DeployEnvironment current() {
        return fromEnv(System.getenv());
    }

    public static DeployEnvironment fromEnv(Map<String, String> environment) {
        String raw = environment == null ? null : environment.get(ENV_VAR);
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(ENV_VAR + " is required (shadow|prod|test)");
        }
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (!RUNTIME_ENVS.contains(id) && !"test".equals(id)) {
            throw new IllegalArgumentException(ENV_VAR + " must be shadow, prod or test: " + raw);
        }
        if ("test".equals(id)) {
            for (String key : rootKeys()) {
                String value = environment.get(key);
                if (value == null || value.isBlank()) {
                    throw new IllegalArgumentException(key + " is required for test environment");
                }
            }
        }
        Path configRoot = root(environment, "QF_CONFIG_ROOT", "/etc/quantlink-fin", id);
        Path dataRoot = root(environment, "QF_DATA_ROOT", "/var/lib/quantlink-fin", id);
        Path logRoot = root(environment, "QF_LOG_ROOT", "/var/log/quantlink-fin", id);
        Path optRoot = root(environment, "QF_OPT_ROOT", "/opt/quantlink-fin", id);
        Path backupRoot = root(environment, "QF_BACKUP_ROOT", "/var/backups/quantlink-fin", id);
        if ("test".equals(id)) {
            for (Path root : new Path[]{configRoot, dataRoot, logRoot, optRoot, backupRoot}) {
                for (String base : PRODUCTION_BASES) {
                    if (root.startsWith(Path.of(base))) {
                        throw new IllegalArgumentException("test root must not use production base: " + root);
                    }
                }
            }
        }
        return new DeployEnvironment(id, configRoot, dataRoot, logRoot, optRoot, backupRoot);
    }

    private static Path root(Map<String, String> environment, String key, String base, String id) {
        String raw = environment.get(key);
        Path path = raw == null || raw.isBlank()
            ? Path.of(base, id)
            : Path.of(raw);
        Path normalized = path.toAbsolutePath().normalize();
        if (!"test".equals(id) && !normalized.endsWith(Path.of(id))) {
            throw new IllegalArgumentException(key + " must end with /" + id + ": " + normalized);
        }
        return normalized;
    }

    private static String[] rootKeys() {
        return new String[]{
            "QF_CONFIG_ROOT", "QF_DATA_ROOT", "QF_LOG_ROOT", "QF_OPT_ROOT", "QF_BACKUP_ROOT"
        };
    }

    public String id() {
        return id;
    }

    public Path configRoot() {
        return configRoot;
    }

    public Path dataRoot() {
        return dataRoot;
    }

    public Path logRoot() {
        return logRoot;
    }

    public Path optRoot() {
        return optRoot;
    }

    public Path backupRoot() {
        return backupRoot;
    }

    public String databaseName() {
        return "quantlink_fin_" + id;
    }

    public void validateDatabaseUrl(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalArgumentException("PostgreSQL URL is required for " + id);
        }
        String trimmed = jdbcUrl.trim();
        int query = trimmed.indexOf('?');
        String withoutQuery = query >= 0 ? trimmed.substring(0, query) : trimmed;
        int slash = withoutQuery.lastIndexOf('/');
        if (slash < 0 || slash == withoutQuery.length() - 1) {
            throw new IllegalArgumentException("Cannot determine PostgreSQL database from URL: " + jdbcUrl);
        }
        validateDatabaseName("PostgreSQL", withoutQuery.substring(slash + 1));
    }

    public void validateClickHouseDb(String database) {
        validateDatabaseName("ClickHouse", database);
    }

    public void validatePgUser(String user) {
        validateAccountName("PostgreSQL", user);
    }

    public void validateClickHouseUser(String user) {
        validateAccountName("ClickHouse", user);
    }

    private void validateAccountName(String system, String user) {
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException(system + " user is required for " + id);
        }
        if ("test".equals(id)) {
            return;
        }
        String expected = "quantlink_" + id;
        if (!expected.equals(user.trim())) {
            throw new IllegalArgumentException(
                system + " user " + user + " does not match " + ENV_VAR + "=" + id
                    + " (expected " + expected + ")");
        }
    }

    public void validateLogDir(String logDir) {
        if (logDir == null || logDir.isBlank()) {
            throw new IllegalArgumentException("LOG_DIR is required for " + id);
        }
        Path path = Path.of(logDir);
        if (!path.isAbsolute()) {
            throw new IllegalArgumentException("LOG_DIR must be absolute: " + logDir);
        }
        Path normalized = path.normalize();
        if (!normalized.startsWith(logRoot)) {
            throw new IllegalArgumentException(
                "LOG_DIR " + normalized + " is outside " + id + " log root " + logRoot);
        }
    }

    private void validateDatabaseName(String system, String database) {
        if (database == null || database.isBlank()) {
            throw new IllegalArgumentException(system + " database is required for " + id);
        }
        String db = database.trim();
        if ("test".equals(id)) {
            if (!db.startsWith("quantlink_fin_test_") || db.length() <= "quantlink_fin_test_".length()) {
                throw new IllegalArgumentException(
                    system + " database for test must start with quantlink_fin_test_: " + db);
            }
            return;
        }
        String expected = databaseName();
        if (!expected.equals(db)) {
            throw new IllegalArgumentException(
                system + " database " + db + " does not match " + ENV_VAR + "=" + id
                    + " (expected " + expected + ")");
        }
    }
}
