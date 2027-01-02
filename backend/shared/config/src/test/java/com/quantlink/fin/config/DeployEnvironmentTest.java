package com.quantlink.fin.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeployEnvironmentTest {
    @Test
    void rejectsMissingEnvironment() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> DeployEnvironment.fromEnv(Map.of()));
        assertEquals(true, ex.getMessage().contains("QF_DEPLOY_ENV"));
    }

    @Test
    void rejectsUnknownEnvironment() {
        assertThrows(IllegalArgumentException.class,
            () -> DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "staging")));
    }

    @Test
    void derivesShadowRoots() {
        DeployEnvironment env = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "shadow"));
        assertEquals("shadow", env.id());
        assertEquals(Path.of("/etc/quantlink-fin/shadow"), env.configRoot());
        assertEquals(Path.of("/var/lib/quantlink-fin/shadow"), env.dataRoot());
        assertEquals(Path.of("/var/log/quantlink-fin/shadow"), env.logRoot());
        assertEquals(Path.of("/opt/quantlink-fin/shadow"), env.optRoot());
        assertEquals(Path.of("/var/backups/quantlink-fin/shadow"), env.backupRoot());
    }

    @Test
    void derivesProdRoots() {
        DeployEnvironment env = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "prod"));
        assertEquals("prod", env.id());
        assertEquals(Path.of("/etc/quantlink-fin/prod"), env.configRoot());
        assertEquals(Path.of("/var/lib/quantlink-fin/prod"), env.dataRoot());
        assertEquals(Path.of("/var/log/quantlink-fin/prod"), env.logRoot());
        assertEquals(Path.of("/opt/quantlink-fin/prod"), env.optRoot());
        assertEquals(Path.of("/var/backups/quantlink-fin/prod"), env.backupRoot());
    }

    @Test
    void shadowValidatesPostgresAndClickHouseDatabases() {
        DeployEnvironment env = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "shadow"));
        env.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow?ssl=false");
        env.validateClickHouseDb("quantlink_fin_shadow");
        assertThrows(IllegalArgumentException.class,
            () -> env.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_prod"));
        assertThrows(IllegalArgumentException.class,
            () -> env.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow_pre"));
        assertThrows(IllegalArgumentException.class, () -> env.validateClickHouseDb("quantlink_fin"));
        assertThrows(IllegalArgumentException.class, () -> env.validateClickHouseDb("quantlink_fin_prod"));
    }

    @Test
    void prodValidatesPostgresAndClickHouseDatabases() {
        DeployEnvironment env = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "prod"));
        env.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_prod");
        env.validateClickHouseDb("quantlink_fin_prod");
        assertThrows(IllegalArgumentException.class,
            () -> env.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow"));
        assertThrows(IllegalArgumentException.class, () -> env.validateClickHouseDb("quantlink_fin"));
    }

    @Test
    void validatesEnvironmentOwnedAccounts() {
        DeployEnvironment shadow = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "shadow"));
        shadow.validatePgUser("quantlink_shadow");
        shadow.validateClickHouseUser("quantlink_shadow");
        assertThrows(IllegalArgumentException.class, () -> shadow.validatePgUser("quantlink_prod"));
        assertThrows(IllegalArgumentException.class, () -> shadow.validateClickHouseUser("default"));
        DeployEnvironment prod = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "prod"));
        prod.validatePgUser("quantlink_prod");
        prod.validateClickHouseUser("quantlink_prod");
        assertThrows(IllegalArgumentException.class, () -> prod.validatePgUser("quantlink_shadow"));
        DeployEnvironment test = DeployEnvironment.fromEnv(testEnv());
        test.validatePgUser("qf_test_user");
        test.validateClickHouseUser("default");
    }

    @Test
    void shadowValidatesLogDirectoryInsideEnvironmentRoot() {
        DeployEnvironment env = DeployEnvironment.fromEnv(Map.of("QF_DEPLOY_ENV", "shadow"));
        env.validateLogDir("/var/log/quantlink-fin/shadow");
        env.validateLogDir("/var/log/quantlink-fin/shadow/agent");
        assertThrows(IllegalArgumentException.class, () -> env.validateLogDir("/var/log/quantlink-fin"));
        assertThrows(IllegalArgumentException.class, () -> env.validateLogDir("/var/log/quantlink-fin/prod"));
    }

    @Test
    void explicitRootOverrideMustEndWithEnvironmentName() {
        Map<String, String> env = Map.of(
            "QF_DEPLOY_ENV", "shadow",
            "QF_CONFIG_ROOT", "/srv/quantlink/shadow");
        DeployEnvironment ok = DeployEnvironment.fromEnv(env);
        assertEquals(Path.of("/srv/quantlink/shadow"), ok.configRoot());
        assertThrows(IllegalArgumentException.class,
            () -> DeployEnvironment.fromEnv(Map.of(
                "QF_DEPLOY_ENV", "shadow",
                "QF_DATA_ROOT", "/srv/quantlink/prod")));
    }

    @Test
    void testEnvironmentRequiresTemporaryRootsAndTestDatabase() {
        Map<String, String> env = testEnv();
        DeployEnvironment e = DeployEnvironment.fromEnv(env);
        assertEquals(Path.of("/tmp/quantlink-env-test/etc"), e.configRoot());
        e.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_test_123");
        e.validateClickHouseDb("quantlink_fin_test_456");
        assertThrows(IllegalArgumentException.class,
            () -> e.validateDatabaseUrl("jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow"));
        assertThrows(IllegalArgumentException.class, () -> e.validateClickHouseDb("quantlink_fin_prod"));

        Map<String, String> missingRoot = new HashMap<>(env);
        missingRoot.remove("QF_CONFIG_ROOT");
        assertThrows(IllegalArgumentException.class, () -> DeployEnvironment.fromEnv(missingRoot));

        Map<String, String> prodRoot = new HashMap<>(env);
        prodRoot.put("QF_CONFIG_ROOT", "/etc/quantlink-fin/shadow");
        assertThrows(IllegalArgumentException.class, () -> DeployEnvironment.fromEnv(prodRoot));
    }

    private static Map<String, String> testEnv() {
        return Map.of(
            "QF_DEPLOY_ENV", "test",
            "QF_CONFIG_ROOT", "/tmp/quantlink-env-test/etc",
            "QF_DATA_ROOT", "/tmp/quantlink-env-test/lib",
            "QF_LOG_ROOT", "/tmp/quantlink-env-test/log",
            "QF_OPT_ROOT", "/tmp/quantlink-env-test/opt",
            "QF_BACKUP_ROOT", "/tmp/quantlink-env-test/backups");
    }
}
