package com.quantlink.fin.control.brokertest;

import com.quantlink.fin.control.mapper.BrokerTestMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The broker test SQL against the real schema (t071); everything is rolled back. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class BrokerTestMapperIT {
    private static final String ACCOUNT = "IT-BROKER-TEST";

    @Test
    void countsOneAccountAndKeepsOneOpenWarning() throws Exception {
        Configuration configuration = new Configuration(new Environment("broker", new JdbcTransactionFactory(),
            new PooledDataSource("org.postgresql.Driver", System.getenv("QF_IT_DB_URL"),
                System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name")),
                System.getenv().getOrDefault("QF_IT_DB_PASSWORD", ""))));
        try (InputStream in = Resources.getResourceAsStream("mapper/BrokerTestMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/BrokerTestMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession(false)) {
            BrokerTestMapper mapper = session.getMapper(BrokerTestMapper.class);
            mapper.insertDuplicate(ACCOUNT, "S1", "ag2702", "BUY", 8000, 1L);
            mapper.insertDuplicate("ANOTHER", "S1", "ag2702", "BUY", 8000, 2L);
            assertEquals(4, mapper.rules(ACCOUNT).size());
            assertEquals(1L, duplicates(mapper).get("window_count"));
            assertNull(duplicates(mapper).get("alert_id"));

            assertEquals(1, mapper.openAlert(ACCOUNT, "DUPLICATE_ORDER_COUNT", 1, 60, 1));
            assertEquals(0, mapper.openAlert(ACCOUNT, "DUPLICATE_ORDER_COUNT", 1, 60, 1));
            long id = ((Number) duplicates(mapper).get("alert_id")).longValue();
            mapper.raisePeak(id, 3);
            assertEquals(1, mapper.resolveAlert(id));
            assertNull(duplicates(mapper).get("alert_id"));

            List<Map<String, Object>> alerts = mapper.alerts(ACCOUNT, 10);
            assertEquals(1, alerts.size());
            assertEquals(3, alerts.get(0).get("peakCount"));
            assertNotNull(alerts.get(0).get("resolvedAt"));
            assertEquals(1, mapper.updateRule("TRADE_COUNT", 7, 30, false));
            session.rollback(true);
        }
    }

    private static Map<String, Object> duplicates(BrokerTestMapper mapper) {
        return mapper.rules(ACCOUNT).stream()
            .filter(row -> "DUPLICATE_ORDER_COUNT".equals(row.get("metric"))).findFirst().orElseThrow();
    }
}
