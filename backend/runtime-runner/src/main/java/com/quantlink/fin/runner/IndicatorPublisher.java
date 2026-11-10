package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sbe.IndicatorValueEncoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.UnsafeBuffer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P1-03 (option A): the Agent owns strategy indicators.
 *
 * <p>The runner loads the enabled EMA/SPREAD definitions for the instruments it
 * trades and publishes values on the indicator stream. The management plane
 * only stores and forwards them; it no longer computes them from ticks.</p>
 */
public final class IndicatorPublisher implements AutoCloseable {
    private static final int BUFFER_SIZE = 4096;
    private static final double EMA_FAST_ALPHA = 2.0 / 13.0;
    private static final double EMA_SLOW_ALPHA = 2.0 / 51.0;

    private record Definition(String id, String type, String symbol) {
    }

    private final Aeron aeron;
    private final Publication publication;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[BUFFER_SIZE]);
    private final String strategyId;
    private final List<Definition> definitions = new ArrayList<>();
    private final Map<String, double[]> ema = new LinkedHashMap<>();
    private final Map<String, double[]> spread = new LinkedHashMap<>();
    private final Map<String, Double> tickSizes = new LinkedHashMap<>();

    public IndicatorPublisher(String aeronDir, String strategyId) {
        Aeron.Context context = new Aeron.Context();
        if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        this.aeron = Aeron.connect(context);
        this.publication = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.INDICATOR);
        this.strategyId = strategyId;
        loadDefinitions();
    }

    private void loadDefinitions() {
        String url = env("QF_DB_URL", "QF_PG_URL",
            "jdbc:postgresql://127.0.0.1:5432/quantlink_fin_shadow");
        String user = env("QF_DB_USER", "QF_PG_USER", "quantlink");
        String password = env("QF_DB_PASSWORD", "QF_PG_PASSWORD", "quantlink");
        String sql = """
            SELECT id, indicator_type, symbol
            FROM indicator_defs
            WHERE enabled AND indicator_type IN ('EMA', 'SPREAD')
            """;
        try (Connection connection = DriverManager.getConnection(url, user, password);
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                definitions.add(new Definition(rs.getString("id"),
                    rs.getString("indicator_type"), rs.getString("symbol")));
            }
        } catch (Exception ignored) {
            // No definitions or no DB: the runner simply publishes nothing.
        }
    }

    public void tickSize(String instrumentId, double tickSize) {
        if (tickSize > 0) tickSizes.put(instrumentId, tickSize);
    }

    /** Called from the strategy loop for every scoped tick. */
    public void onTick(String instrumentId, double bid, double ask, double last) {
        double price = last > 0 ? last : (bid + ask) / 2;
        if (price <= 0) return;
        double[] values = ema.computeIfAbsent(instrumentId, ignored -> new double[]{price, price});
        values[0] += EMA_FAST_ALPHA * (price - values[0]);
        values[1] += EMA_SLOW_ALPHA * (price - values[1]);
        if (bid > 0 && ask > 0) {
            double tickSize = tickSizes.getOrDefault(instrumentId, 0.0);
            double ticks = tickSize > 0 ? (ask - bid) / tickSize : (ask - bid);
            spread.put(instrumentId, new double[]{ticks});
        }
    }

    /** Publishes the current values; call at most once per second. */
    public void publish(long timestampNanos) {
        if (definitions.isEmpty()) return;
        for (Definition definition : definitions) {
            double value;
            boolean stale;
            if ("EMA".equals(definition.type())) {
                double[] values = ema.get(definition.symbol());
                stale = values == null;
                value = stale ? 0 : values[0] - values[1];
            } else if ("SPREAD".equals(definition.type())) {
                double[] values = spread.get(definition.symbol());
                stale = values == null;
                value = stale ? 0 : values[0];
            } else {
                continue;
            }
            IndicatorValueEncoder encoder = new IndicatorValueEncoder()
                .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
                .strategyId(strategyId)
                .indicatorId(definition.id())
                .value(value)
                .timestamp(timestampNanos)
                .stale((short) (stale ? 1 : 0));
            publication.offer(buffer, 0, encoder.encodedLength());
        }
    }

    private static String env(String key, String legacy, String fallback) {
        String value = System.getenv(key);
        if ((value == null || value.isBlank()) && legacy != null) value = System.getenv(legacy);
        if (value == null || value.isBlank()) value = System.getProperty(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    @Override
    public void close() {
        publication.close();
        aeron.close();
    }
}
