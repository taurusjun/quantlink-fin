package com.quantlink.fin.runner.db;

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
        String url = env("QF_DB_URL", "QF_PG_URL",
            "jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow");
        String user = env("QF_DB_USER", "QF_PG_USER", "quantlink");
        String password = env("QF_DB_PASSWORD", "QF_PG_PASSWORD", "quantlink");
        PooledDataSource dataSource = new PooledDataSource(
            "org.postgresql.Driver", url, user, password);
        Environment environment = new Environment("runner",
            new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(DeploymentMapper.class);
        configuration.addMapper(IndicatorDefMapper.class);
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
}
