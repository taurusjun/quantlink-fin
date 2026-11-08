package com.quantlink.fin.control.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.ApiMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional venue-level reconciliation for SimLocal. It compares the gateway
 * snapshot with the control-plane materialized view. CTP keeps its own gate.
 */
@Service
public class SimLocalVenueReconciler implements VenueReconciler {
    private final ApiMapper mapper;
    private final ObjectMapper json = new ObjectMapper();
    private final boolean enabled;
    private final String accountId;
    private final Path snapshotPath;

    public SimLocalVenueReconciler(
        ApiMapper mapper,
        @Value("${qf.recon.simlocal.enabled:false}") boolean enabled,
        @Value("${qf.recon.simlocal.account:SIMLOCAL-001}") String accountId,
        @Value("${qf.recon.simlocal.snapshot:/var/lib/quantlink-fin/sim-exchange-snapshot.json}")
        String snapshot) {
        this.mapper = mapper;
        this.enabled = enabled;
        this.accountId = accountId;
        this.snapshotPath = Path.of(snapshot);
    }

    @Override
    public Result check() {
        if (!enabled) {
            return new VenueReconciler.Result(true, "LOCAL_ONLY", false, 0, 0, List.of());
        }
        if (!Files.isRegularFile(snapshotPath)) {
            return new VenueReconciler.Result(false, "SIMLOCAL_VENUE", false, 0, 0,
                List.of("snapshot missing: " + snapshotPath));
        }
        try {
            JsonNode venue = json.readTree(Files.readString(snapshotPath));
            long snapshotTs = venue.path("ts").asLong(0);
            if (snapshotTs > 0 && System.currentTimeMillis() - snapshotTs > 5_000) {
                return new VenueReconciler.Result(false, "SIMLOCAL_VENUE", true, 0, 0,
                    List.of("snapshot stale: ageMs=" + (System.currentTimeMillis() - snapshotTs)));
            }
            Map<Long, JsonNode> venueOrders = new LinkedHashMap<>();
            for (JsonNode order : venue.path("orders")) {
                venueOrders.put(order.path("clientOrderId").asLong(), order);
            }
            Map<Long, Map<String, Object>> localOrders = new LinkedHashMap<>();
            for (Map<String, Object> order : mapper.listOrders()) {
                if (!accountId.equals(String.valueOf(order.get("account_id")))) continue;
                String status = String.valueOf(order.get("status"));
                if (List.of("NEW", "OPEN", "PARTIAL", "SENT",
                    "CANCEL_REQUESTED", "CANCEL_FAILED").contains(status)) {
                    localOrders.put(((Number) order.get("client_order_id")).longValue(), order);
                }
            }
            List<String> differences = new ArrayList<>();
            for (Long id : localOrders.keySet()) {
                if (!venueOrders.containsKey(id)) differences.add("missing_at_venue order=" + id);
            }
            for (Long id : venueOrders.keySet()) {
                if (!localOrders.containsKey(id)) differences.add("missing_locally order=" + id);
            }
            for (Long id : localOrders.keySet()) {
                JsonNode venueOrder = venueOrders.get(id);
                if (venueOrder == null) continue;
                Map<String, Object> local = localOrders.get(id);
                int qty = ((Number) local.get("qty")).intValue();
                int filled = ((Number) local.get("filled_qty")).intValue();
                int localRemaining = qty - filled;
                int venueRemaining = venueOrder.path("remaining").asInt();
                if (localRemaining != venueRemaining) {
                    differences.add("remaining order=" + id + " local=" + localRemaining
                        + " venue=" + venueRemaining);
                }
                int venueFilled = venueOrder.path("filled").asInt();
                if (filled != venueFilled) {
                    differences.add("filled order=" + id + " local=" + filled
                        + " venue=" + venueFilled);
                }
                double localPrice = ((Number) local.get("price")).doubleValue();
                double venuePrice = venueOrder.path("price").asDouble();
                if (Math.abs(localPrice - venuePrice) > 1e-6) {
                    differences.add("price order=" + id + " local=" + localPrice
                        + " venue=" + venuePrice);
                }
                if (!String.valueOf(local.get("side")).equals(venueOrder.path("side").asText())) {
                    differences.add("side order=" + id);
                }
            }
            Map<String, Integer> localPositions = new LinkedHashMap<>();
            for (Map<String, Object> position : mapper.listPositions()) {
                if (!accountId.equals(String.valueOf(position.get("account_id")))) continue;
                localPositions.put(String.valueOf(position.get("instrument_id")),
                    ((Number) position.get("long_qty")).intValue()
                        - ((Number) position.get("short_qty")).intValue());
            }
            Map<String, Integer> venuePositions = new LinkedHashMap<>();
            for (JsonNode position : venue.path("positions")) {
                venuePositions.put(position.path("instrumentId").asText(),
                    position.path("netQty").asInt());
            }
            for (String instrument : union(localPositions.keySet(), venuePositions.keySet())) {
                int local = localPositions.getOrDefault(instrument, 0);
                int venueNet = venuePositions.getOrDefault(instrument, 0);
                if (local != venueNet) {
                    differences.add("position instrument=" + instrument
                        + " local=" + local + " venue=" + venueNet);
                }
            }
            return new VenueReconciler.Result(differences.isEmpty(), "SIMLOCAL_VENUE", true,
                localOrders.size(), venueOrders.size(), differences);
        } catch (Exception ex) {
            return new VenueReconciler.Result(false, "SIMLOCAL_VENUE", false, 0, 0,
                List.of("reconciliation error: " + ex.getMessage()));
        }
    }

    private static List<String> union(java.util.Set<String> left, java.util.Set<String> right) {
        java.util.Set<String> all = new java.util.TreeSet<>(left);
        all.addAll(right);
        return new ArrayList<>(all);
    }
}
