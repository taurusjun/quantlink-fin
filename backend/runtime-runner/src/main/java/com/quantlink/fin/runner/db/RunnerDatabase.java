package com.quantlink.fin.runner.db;

import com.quantlink.fin.config.DeployEnvironment;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

import java.util.function.Function;

/**
 * Startup-only MyBatis access for the runtime runner.
 *
 * <p>The runner has no Spring context, so the factory is built by hand. This is
 * the only place allowed to touch JDBC; the strategy loop must never call it
 * (see java-code-review rule 4).</p>
 */
public final class RunnerDatabase {
    private static volatile SqlSessionFactory factory;

    private RunnerDatabase() {
    }

    public static SqlSessionFactory factory() {
        SqlSessionFactory local = factory;
        if (local != null) return local;
        synchronized (RunnerDatabase.class) {
            if (factory == null) factory = build();
            return factory;
        }
    }

    private static SqlSessionFactory build() {
        DeployEnvironment deployEnvironment = DeployEnvironment.current();
        String url = requiredEnv("QF_DB_URL", "QF_PG_URL");
        deployEnvironment.validateDatabaseUrl(url);
        String user = requiredEnv("QF_DB_USER", "QF_PG_USER");
        deployEnvironment.validatePgUser(user);
        String password = env("QF_DB_PASSWORD", "QF_PG_PASSWORD", "");
        PooledDataSource dataSource = new PooledDataSource(
            "org.postgresql.Driver", url, user, password);
        Environment environment = new Environment("runner",
            new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(DeploymentMapper.class);
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    public static <T, R> R withMapper(Class<T> mapper, Function<T, R> work) {
        try (SqlSession session = factory().openSession()) {
            return work.apply(session.getMapper(mapper));
        }
    }

    private static String env(String key, String legacy, String fallback) {
        String value = System.getenv(key);
        if ((value == null || value.isBlank()) && legacy != null) value = System.getenv(legacy);
        if (value == null || value.isBlank()) value = System.getProperty(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String requiredEnv(String key, String legacy) {
        String value = env(key, legacy, null);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " (or " + legacy + ") is required");
        }
        return value;
    }
}
