package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Repairs the narrow crash window where one side of the SimLocal venue/book
 * pair has a working order the other side does not. It waits a grace period so
 * consumer/venue lag does not cancel fresh orders.
 */
@Service
public class SimLocalVenueRepair {
    private static final Logger log = LoggerFactory.getLogger(SimLocalVenueRepair.class);
    private static final long GRACE_MILLIS = 10_000;

    private final ApiMapper mapper;
    private final StrategyOrderMapper orders;
    private final ManualOrderPublisher publisher;
    private final ObjectMapper json = new ObjectMapper();
    private final String accountId;
    private final Path snapshotPath;
    private final Map<Long, Long> missingAtVenueSince = new HashMap<>();
    private final Map<Long, Long> missingLocallySince = new HashMap<>();

    public SimLocalVenueRepair(
        ApiMapper mapper,
        StrategyOrderMapper orders,
        ManualOrderPublisher publisher,
        @Value("${qf.recon.simlocal.account:SIMLOCAL-001}") String accountId,
        @Value("${qf.recon.simlocal.snapshot:/var/lib/quantlink-fin/sim-exchange-snapshot.json}")
        String snapshotPath) {
        this.mapper = mapper;
        this.orders = orders;
        this.publisher = publisher;
        this.accountId = accountId;
        this.snapshotPath = Path.of(snapshotPath);
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 15_000)
    public void repair() {
        if (!Files.isRegularFile(snapshotPath)) return;
        try {
            JsonNode venue = json.readTree(Files.readString(snapshotPath));
            long ts = venue.path("ts").asLong(0);
            if (ts == 0 || System.currentTimeMillis() - ts > 5_000) return;

            Map<Long, Map<String, Object>> local = new LinkedHashMap<>();
            for (Map<String, Object> order : mapper.listOrders()) {
                if (!accountId.equals(String.valueOf(order.get("account_id")))) continue;
                String status = String.valueOf(order.get("status"));
                if (List.of("NEW", "OPEN", "PARTIAL", "SENT",
                    "CANCEL_REQUESTED", "CANCEL_FAILED").contains(status)) {
                    local.put(((Number) order.get("client_order_id")).longValue(), order);
                }
            }
            Map<Long, JsonNode> venueOrders = new LinkedHashMap<>();
            for (JsonNode order : venue.path("orders")) {
                venueOrders.put(order.path("clientOrderId").asLong(), order);
            }

            long now = System.currentTimeMillis();
            for (Map.Entry<Long, Map<String, Object>> entry : local.entrySet()) {
                if (venueOrders.containsKey(entry.getKey())) {
                    missingAtVenueSince.remove(entry.getKey());
                    continue;
                }
                long created = timestamp(entry.getValue().get("created_at"));
                long first = missingAtVenueSince.computeIfAbsent(entry.getKey(),
                    ignored -> now);
                if (created > 0 && created > now - GRACE_MILLIS) continue;
                if (now - first >= GRACE_MILLIS) {
                    orders.updateOrderStatus(entry.getKey(), "REJECTED", null);
                    missingAtVenueSince.remove(entry.getKey());
                    log.warn("[simlocal-repair] local order missing at venue id={} -> REJECTED",
                        entry.getKey(), QuantLinkLog.event("fin.control.market_data.sim_local_venue_repair"));
                }
            }
            for (Map.Entry<Long, JsonNode> entry : venueOrders.entrySet()) {
                if (local.containsKey(entry.getKey())) {
                    missingLocallySince.remove(entry.getKey());
                    continue;
                }
                long first = missingLocallySince.computeIfAbsent(entry.getKey(),
                    ignored -> now);
                if (now - first >= GRACE_MILLIS) {
                    JsonNode order = entry.getValue();
                    publisher.publishCancel(entry.getKey(), accountId,
                        order.path("instrumentId").asText(""));
                    missingLocallySince.remove(entry.getKey());
                    log.warn("[simlocal-repair] venue order missing locally id={} -> cancel sent",
                        entry.getKey(), QuantLinkLog.event("fin.control.market_data.sim_local_venue_repair"));
                }
            }
            missingAtVenueSince.keySet().removeIf(id -> !local.containsKey(id));
            missingLocallySince.keySet().removeIf(id -> !venueOrders.containsKey(id));
        } catch (Exception ex) {
            log.warn("[simlocal-repair] failed: {}", ex.getMessage(), QuantLinkLog.event("fin.control.market_data.sim_local_venue_repair"));
        }
    }

    private static long timestamp(Object value) {
        if (value instanceof java.sql.Timestamp ts) return ts.toInstant().toEpochMilli();
        if (value instanceof Instant instant) return instant.toEpochMilli();
        return 0;
    }
}
