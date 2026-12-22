package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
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
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A session's fills of one chain against the real schema; everything is rolled back. */
@EnabledIfEnvironmentVariable(named = "QF_IT_DB_URL", matches = ".+")
class SessionTradesIT {
    private static final String BOOK = "00000000-0000-0000-0000-0000000017a0";

    @Test
    void onlyThisChainsFillsSinceTheSessionStartNewestFirst() throws Exception {
        String url = System.getenv("QF_IT_DB_URL");
        String user = System.getenv().getOrDefault("QF_IT_DB_USER", System.getProperty("user.name"));
        String password = System.getenv().getOrDefault("QF_IT_DB_PASSWORD", "");
        Configuration configuration = new Configuration(new Environment("trades", new JdbcTransactionFactory(),
            new PooledDataSource("org.postgresql.Driver", url, user, password)));
        try (InputStream in = Resources.getResourceAsStream("mapper/ApiMapper.xml")) {
            new XMLMapperBuilder(in, configuration, "mapper/ApiMapper.xml", configuration.getSqlFragments()).parse();
        }
        try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession(false)) {
            Connection connection = session.getConnection();
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO books (book_id, book_type, display_name) "
                    + "SELECT '" + BOOK + "', book_type, 'IT-TRADES' FROM books LIMIT 1");
            }
            Instant start = Instant.parse("2031-03-03T00:45:00Z");
            insert(connection, "a", "zz2702", start.minusSeconds(1));
            insert(connection, "b", "zz2702", start);
            insert(connection, "c", "zz2702C8000", start.plusSeconds(10));
            insert(connection, "d", "zz2702-P-7600", start.plusSeconds(20));
            insert(connection, "e", "zz27021", start.plusSeconds(30));
            insert(connection, "f", "zz2703C8000", start.plusSeconds(30));
            ApiMapper mapper = session.getMapper(ApiMapper.class);
            List<Map<String, Object>> rows = mapper.sessionTrades(Timestamp.from(start), null, "zz2702", 10);
            assertEquals(List.of("IT-d", "IT-c", "IT-b"), rows.stream().map(row -> row.get("trade_id")).toList());
            assertEquals(start.plusSeconds(20).toEpochMilli(), ((Number) rows.get(0).get("traded_at")).longValue());
            assertEquals(0, mapper.sessionTrades(Timestamp.from(start), "another", "zz2702", 10).size());
            assertEquals(1, mapper.sessionTrades(Timestamp.from(start), null, "zz2702", 1).size());
            session.rollback(true);
        }
    }

    private static void insert(Connection connection, String id, String instrument, Instant at) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO trades (trade_id, account_id, book_id, counterparty_id, exchange, "
                + "client_order_id, instrument_id, side, price, qty, created_at) VALUES ('IT-" + id + "', 'IT-TRADES', '" + BOOK + "', 'IT', 'SHFE', 1, '" + instrument
                + "', 'BUY', 10, 1, '" + at + "')");
        }
    }
}
