package com.quantlink.fin.control.aeron;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.StrategyRuntimeCache;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.StrategyPnlDecoder;
import com.quantlink.fin.sbe.StrategyPositionDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consumes Agent-published strategy PnL/positions. It never recalculates them.
 */
@Component
public class StrategyRuntimeConsumer {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final StrategyRuntimeCache cache;
    private final MarketDataBroadcaster broadcaster;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private Subscription pnlSubscription;
    private Subscription positionSubscription;
    private Thread worker;
    private volatile boolean running;
    private final Map<String, List<Map<String, Object>>> positions = new ConcurrentHashMap<>();

    public StrategyRuntimeConsumer(StrategyRuntimeCache cache,
                                   MarketDataBroadcaster broadcaster,
                                   @Value("${qf.aeron.enabled:false}") boolean enabled,
                                   @Value("${qf.aeron.dir:}") String aeronDir) {
        this.cache = cache;
        this.broadcaster = broadcaster;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
            aeron = Aeron.connect(context);
            pnlSubscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.STRATEGY_PNL);
            positionSubscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.STRATEGY_POSITION);
            running = true;
            worker = new Thread(this::run, "qf-strategy-runtime");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running) {
            pnlSubscription.poll(this::onPnl, 20);
            positionSubscription.poll(this::onPosition, 20);
            try {
                Thread.sleep(2);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void onPnl(org.agrona.DirectBuffer buffer, int offset, int length,
                       io.aeron.logbuffer.Header header) {
        try {
            StrategyPnlDecoder decoder = new StrategyPnlDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String strategyId = trim(decoder.strategyId());
            long epochNanos = decoder.timestamp();
            if (epochNanos < 1_000_000_000_000L) {
                epochNanos = System.currentTimeMillis() * 1_000_000L;
            }
            String asOf = Instant.ofEpochSecond(epochNanos / 1_000_000_000L,
                epochNanos % 1_000_000_000L).toString();
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("strategyId", strategyId);
            value.put("deploymentId", decoder.deploymentId());
            value.put("generation", decoder.generation());
            value.put("positionEpoch", decoder.positionEpoch());
            value.put("cashFlow", decoder.cashFlow());
            value.put("realized", decoder.realized());
            value.put("unrealized", decoder.unrealized());
            value.put("fees", decoder.fees());
            value.put("pnl", decoder.pnl());
            value.put("markSource", decoder.markSource().name());
            value.put("stale", decoder.stale() != 0);
            value.put("source", "AGENT");
            value.put("asOf", asOf);
            value.put("positions", positions.getOrDefault(strategyId, List.of()));
            cache.putPnl(strategyId, value);
            broadcaster.broadcast("{\"type\":\"strategy_pnl\",\"strategyId\":\""
                + strategyId.replace("\"", "\\\"") + "\",\"cashFlow\":" + decoder.cashFlow()
                + ",\"realized\":" + decoder.realized()
                + ",\"unrealized\":" + decoder.unrealized()
                + ",\"fees\":" + decoder.fees()
                + ",\"pnl\":" + decoder.pnl()
                + ",\"markSource\":\"" + decoder.markSource().name()
                + "\",\"stale\":" + (decoder.stale() != 0)
                + ",\"source\":\"AGENT\",\"asOf\":\"" + asOf + "\"}");
        } catch (Exception ex) {
            // malformed/duplicate message: keep the last cache value
        }
    }

    private void onPosition(org.agrona.DirectBuffer buffer, int offset, int length,
                            io.aeron.logbuffer.Header header) {
        try {
            StrategyPositionDecoder decoder = new StrategyPositionDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String strategyId = trim(decoder.strategyId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("strategyId", strategyId);
            row.put("accountId", trim(decoder.accountId()));
            row.put("counterpartyId", trim(decoder.counterpartyId()));
            row.put("exchange", trim(decoder.exchange()));
            row.put("instrumentId", trim(decoder.instrumentId()));
            row.put("longQty", decoder.longQty());
            row.put("shortQty", decoder.shortQty());
            row.put("avgPrice", decoder.avgPrice());
            row.put("realized", decoder.realized());
            row.put("fees", decoder.fees());
            row.put("positionEpoch", decoder.positionEpoch());
            row.put("asOf", Instant.ofEpochSecond(decoder.timestamp() / 1_000_000_000L,
                decoder.timestamp() % 1_000_000_000L).toString());
            List<Map<String, Object>> current = new ArrayList<>(
                positions.getOrDefault(strategyId, List.of()));
            current.removeIf(item -> decoder.instrumentId().equals(item.get("instrumentId")));
            current.add(row);
            positions.put(strategyId, current);
            cache.putPositions(strategyId, current);
            broadcaster.broadcast(JSON.writeValueAsString(withType("strategy_position", row)));
        } catch (Exception ex) {
            // malformed/duplicate message: keep the last cache value
        }
    }

    private static Map<String, Object> withType(String type, Map<String, Object> payload) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.putAll(payload);
        return out;
    }

    private static String trim(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) != 0) end++;
        return value.substring(0, end).trim();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (worker != null) worker.interrupt();
        if (pnlSubscription != null) pnlSubscription.close();
        if (positionSubscription != null) positionSubscription.close();
        if (aeron != null) aeron.close();
    }
}
