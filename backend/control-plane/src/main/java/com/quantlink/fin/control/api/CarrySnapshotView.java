package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read model of the volatility desk: projects the snapshots the runner
 * published into API views. It only reads fields the runner computed and
 * counts them; it never derives a price, a vol or an opportunity.
 */
public final class CarrySnapshotView {
    /** The runner publishes once a second; older snapshots are flagged, not trusted. */
    public static final long STALE_AFTER_MS = 5_000;
    public static final String NOT_RUNNING = "NOT_RUNNING";

    private static final ObjectMapper JSON = new ObjectMapper();

    private CarrySnapshotView() {
    }

    public record Snapshot(String strategyId, String version, Map<String, Object> state,
                           long ageMs, boolean stale) {
        public List<Map<String, Object>> expiries() {
            return rows(state.get("expiries"));
        }

        public Map<String, Object> expiry(int expiry) {
            for (Map<String, Object> row : expiries()) {
                if ((int) number(row.get("expiry")) == expiry) return row;
            }
            return null;
        }

        public Set<Integer> expiryNumbers() {
            Set<Integer> out = new LinkedHashSet<>();
            for (Map<String, Object> row : expiries()) out.add((int) number(row.get("expiry")));
            return out;
        }
    }

    public static Snapshot parse(Map<String, Object> row, long now) {
        if (row == null) return null;
        Map<String, Object> state;
        try {
            state = JSON.readValue(String.valueOf(row.get("state_json")), Map.class);
        } catch (JsonProcessingException | ClassCastException ex) {
            return null;
        }
        long updated = epochMillis(row.get("updated_at"));
        long age = updated > 0 ? Math.max(0, now - updated) : Long.MAX_VALUE;
        return new Snapshot(String.valueOf(row.get("strategy_id")),
            String.valueOf(row.get("version")), state, age, age > STALE_AFTER_MS);
    }

    /** One matrix row per strategy and expiry; rows without a snapshot come from the config. */
    public static List<Map<String, Object>> rows(Map<String, Object> strategy, Snapshot snapshot) {
        CarryParams.CarryBlock block = CarryParams.carryBlock(text(strategy.get("config_json")));
        String strategyId = text(strategy.get("id"));
        String product = snapshot == null || text(snapshot.state().get("product")).isBlank()
            ? block.product() : text(snapshot.state().get("product"));
        String productName = snapshot == null
            || text(snapshot.state().get("productName")).isBlank()
            ? block.productName() : text(snapshot.state().get("productName"));
        String version = snapshot == null ? text(strategy.get("current_version"))
            : snapshot.version();
        String runState = StrategyCenterController.runState(strategy);
        List<Map<String, Object>> out = new ArrayList<>();
        if (snapshot == null) {
            block.underlyings().forEach((expiry, underlyingId) -> {
                Map<String, Object> row = baseRow(strategyId, product, productName, runState,
                    version, snapshot);
                row.put("expiry", expiry);
                row.put("underlyingId", underlyingId);
                row.put("openState", NOT_RUNNING);
                row.put("blockReasons", List.of("RUNNER_NOT_RUNNING"));
                out.add(row);
            });
            return out;
        }
        for (Map<String, Object> expiry : snapshot.expiries()) {
            Map<String, Object> row = baseRow(strategyId, product, productName, runState,
                version, snapshot);
            row.put("expiry", (int) number(expiry.get("expiry")));
            row.put("underlyingId", expiry.get("underlyingId"));
            row.put("expiryDate", expiry.get("expiryDate"));
            row.put("curveStatus", expiry.get("curveStatus"));
            row.put("bandStatus", expiry.get("bandStatus"));
            row.put("openState", expiry.get("openState"));
            row.put("blockReasons", expiry.getOrDefault("blockReasons", List.of()));
            // Blocked months hide their opportunities: a dash, never a zero.
            row.put("buyOpportunities", expiry.get("buyOpportunities"));
            row.put("sellOpportunities", expiry.get("sellOpportunities"));
            row.put("netDeltaLots", expiry.get("netDeltaLots"));
            row.put("opportunities", opportunities(expiry));
            out.add(row);
        }
        return out;
    }

    public static List<Map<String, Object>> opportunities(Map<String, Object> expiry) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> contract : rows(expiry.get("contracts"))) {
            Object opportunity = contract.get("opportunity");
            if (opportunity == null) continue;
            boolean buy = "BUY".equals(opportunity);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("instrumentId", contract.get("instrumentId"));
            row.put("code", contract.get("code"));
            row.put("side", opportunity);
            row.put("price", buy ? contract.get("ask") : contract.get("bid"));
            row.put("qty", buy ? contract.get("askQty") : contract.get("bidQty"));
            row.put("limit", buy ? contract.get("buyCap") : contract.get("sellFloor"));
            out.add(row);
        }
        return out;
    }

    /** Instrument ids of an expiry's contracts; empty when the runner has not published yet. */
    public static Set<String> instruments(Map<String, Object> expiry) {
        Set<String> out = new LinkedHashSet<>();
        if (expiry == null) return out;
        for (Map<String, Object> contract : rows(expiry.get("contracts"))) {
            out.add(text(contract.get("instrumentId")));
        }
        return out;
    }

    /** The runner's preview of a draft, valid only while the draft hash still matches. */
    public static Map<String, Object> preview(Snapshot snapshot, int expiry, String draftHash) {
        if (snapshot == null || draftHash == null) return null;
        for (Map<String, Object> preview : rows(snapshot.state().get("drafts"))) {
            if ((int) number(preview.get("expiry")) == expiry
                && draftHash.equals(text(preview.get("draftHash")))) {
                return preview;
            }
        }
        return null;
    }

    private static Map<String, Object> baseRow(String strategyId, String product,
                                               String productName, String runState,
                                               String version, Snapshot snapshot) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("strategyId", strategyId);
        row.put("product", product);
        row.put("productName", productName);
        row.put("version", version);
        row.put("deploymentState", runState);
        row.put("stale", snapshot != null && snapshot.stale());
        row.put("stateAgeMs", snapshot == null ? null : snapshot.ageMs());
        return row;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> rows(Object value) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    public static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static long epochMillis(Object value) {
        if (value instanceof Timestamp timestamp) return timestamp.getTime();
        if (value instanceof OffsetDateTime time) return time.toInstant().toEpochMilli();
        if (value instanceof Date date) return date.getTime();
        return 0;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
