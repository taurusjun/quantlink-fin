package com.quantlink.fin.control.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.ApiMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Venue-level reconciliation for the standalone Sim Venue.
 *
 * <p>It compares the venue snapshot (open orders and net positions) with the
 * control-plane materialized view. The control-plane account cash is
 * intentionally not compared: Sim Venue has its own initial cash and fee
 * ledger. The venue journal sequence gap is checked from health.json.
 */
@Service
public class SimVenueReconciler implements VenueReconciler {
    private static final Set<String> OPEN_STATUSES = Set.of(
        "NEW", "OPEN", "PARTIAL", "SENT", "CANCEL_REQUESTED", "CANCEL_FAILED");

    private final ApiMapper mapper;
    private final ObjectMapper json = new ObjectMapper();
    private final boolean enabled;
    private final String accountId;
    private final Path snapshotPath;
    private final Path healthPath;

    public SimVenueReconciler(
        ApiMapper mapper,
        @Value("${qf.recon.simvenue.enabled:true}") boolean enabled,
        @Value("${qf.recon.simvenue.account:SIMVENUE-001}") String accountId,
        @Value("${qf.recon.simvenue.snapshot:/var/lib/quantlink-fin/sim-venue-simvenue/snapshot.json}")
        String snapshot,
        @Value("${qf.recon.simvenue.health:/var/lib/quantlink-fin/sim-venue-simvenue/health.json}")
        String health) {
        this.mapper = mapper;
        this.enabled = enabled;
        this.accountId = accountId;
        this.snapshotPath = Path.of(snapshot);
        this.healthPath = Path.of(health);
    }

    @Override
    public Result check() {
        if (!enabled) {
            return new Result(true, "LOCAL_ONLY", false, 0, 0, List.of());
        }
        try {
            Map<Long, JsonNode> venueOrders = new LinkedHashMap<>();
            Map<String, Integer> venuePositions = new LinkedHashMap<>();
            boolean snapshotAvailable = Files.isRegularFile(snapshotPath);
            if (snapshotAvailable) {
                JsonNode venue = json.readTree(Files.readString(snapshotPath));
                String snapshotAccount = venue.path("accountId").asText("");
                List<String> accountDifferences = new ArrayList<>();
                if (!accountId.equals(snapshotAccount)) {
                    accountDifferences.add("account snapshot=" + snapshotAccount
                        + " expected=" + accountId);
                }
                for (JsonNode order : venue.path("orders")) {
                    venueOrders.put(order.path("clientOrderId").asLong(), order);
                }
                for (JsonNode position : venue.path("positions")) {
                    venuePositions.put(position.path("instrumentId").asText(),
                        position.path("netQty").asInt());
                }
                boolean healthFresh = appendHealthGap(accountDifferences);
                return compare(venueOrders, venuePositions, accountDifferences,
                    "SIMVENUE_VENUE", healthFresh);
            }

            // A freshly reset venue has no snapshot until its first event. Its
            // health file still gives us an authoritative empty state.
            if (Files.isRegularFile(healthPath)) {
                JsonNode health = json.readTree(Files.readString(healthPath));
                String healthAccount = health.path("accountId").asText("");
                List<String> accountDifferences = new ArrayList<>();
                if (!accountId.equals(healthAccount)) {
                    accountDifferences.add("account health=" + healthAccount
                        + " expected=" + accountId);
                }
                int venueOrderCount = health.path("orders").asInt(0);
                int venuePositionCount = health.path("positions").asInt(0);
                long sequenceGap = health.path("sequenceGap").asLong(0);
                if (sequenceGap > 0) {
                    accountDifferences.add("venue sequenceGap=" + sequenceGap);
                }
                if (venueOrderCount == 0 && venuePositionCount == 0) {
                    return compare(Map.of(), Map.of(), accountDifferences,
                        "SIMVENUE_VENUE", healthFresh(health, accountDifferences));
                }
            }
            return new Result(false, "SIMVENUE_VENUE", false, 0, 0,
                List.of("snapshot missing and venue is not empty: " + snapshotPath));
        } catch (Exception ex) {
            return new Result(false, "SIMVENUE_VENUE", false, 0, 0,
                List.of("reconciliation error: " + ex.getMessage()));
        }
    }

    private boolean appendHealthGap(List<String> differences) throws IOException {
        if (!Files.isRegularFile(healthPath)) {
            differences.add("venue health missing: " + healthPath);
            return false;
        }
        JsonNode health = json.readTree(Files.readString(healthPath));
        long sequenceGap = health.path("sequenceGap").asLong(0);
        if (sequenceGap > 0) {
            differences.add("venue sequenceGap=" + sequenceGap);
        }
        return healthFresh(health, differences);
    }

    private boolean healthFresh(JsonNode health, List<String> differences) {
        long healthAt = health.path("healthAt").asLong(0);
        long age = healthAt == 0 ? Long.MAX_VALUE : Math.max(0, System.currentTimeMillis() - healthAt);
        if (age > 10_000) {
            differences.add("venue health stale ageMs=" + age);
            return false;
        }
        if (!health.path("connected").asBoolean(false)) {
            differences.add("venue market data disconnected");
            return false;
        }
        return true;
    }

    private Result compare(Map<Long, JsonNode> venueOrders,
                           Map<String, Integer> venuePositions,
                           List<String> differences, String scope, boolean available) {
        Map<Long, Map<String, Object>> localOrders = new LinkedHashMap<>();
        for (Map<String, Object> order : mapper.listOrders()) {
            if (!accountId.equals(String.valueOf(order.get("account_id")))) continue;
            if (!OPEN_STATUSES.contains(String.valueOf(order.get("status")))) continue;
            localOrders.put(((Number) order.get("client_order_id")).longValue(), order);
        }
        for (Long id : localOrders.keySet()) {
            if (!venueOrders.containsKey(id)) differences.add("missing_at_venue order=" + id);
        }
        for (Long id : venueOrders.keySet()) {
            if (!localOrders.containsKey(id)) differences.add("missing_locally order=" + id);
        }
        for (Map.Entry<Long, Map<String, Object>> entry : localOrders.entrySet()) {
            JsonNode venueOrder = venueOrders.get(entry.getKey());
            if (venueOrder == null) continue;
            Map<String, Object> local = entry.getValue();
            int qty = ((Number) local.get("qty")).intValue();
            int filled = ((Number) local.get("filled_qty")).intValue();
            int localRemaining = qty - filled;
            int venueRemaining = venueOrder.path("remaining").asInt();
            if (localRemaining != venueRemaining) {
                differences.add("remaining order=" + entry.getKey()
                    + " local=" + localRemaining + " venue=" + venueRemaining);
            }
            int venueFilled = venueOrder.path("filled").asInt();
            if (filled != venueFilled) {
                differences.add("filled order=" + entry.getKey()
                    + " local=" + filled + " venue=" + venueFilled);
            }
            double localPrice = ((Number) local.get("price")).doubleValue();
            double venuePrice = venueOrder.path("price").asDouble();
            if (Math.abs(localPrice - venuePrice) > 1e-6) {
                differences.add("price order=" + entry.getKey()
                    + " local=" + localPrice + " venue=" + venuePrice);
            }
            if (!String.valueOf(local.get("side")).equals(venueOrder.path("side").asText())) {
                differences.add("side order=" + entry.getKey());
            }
        }

        Map<String, Integer> localPositions = new LinkedHashMap<>();
        for (Map<String, Object> position : mapper.listPositionLedger()) {
            if (!accountId.equals(String.valueOf(position.get("account_id")))) continue;
            localPositions.put(String.valueOf(position.get("instrument_id")),
                ((Number) position.get("long_qty")).intValue()
                    - ((Number) position.get("short_qty")).intValue());
        }
        Set<String> instruments = new TreeSet<>(localPositions.keySet());
        instruments.addAll(venuePositions.keySet());
        for (String instrument : instruments) {
            int local = localPositions.getOrDefault(instrument, 0);
            int venue = venuePositions.getOrDefault(instrument, 0);
            if (local != venue) {
                differences.add("position instrument=" + instrument
                    + " local=" + local + " venue=" + venue);
            }
        }
        return new Result(differences.isEmpty(), scope, available,
            localOrders.size(), venueOrders.size(), differences);
    }
}
