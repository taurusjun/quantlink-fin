package com.quantlink.fin.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.carry.CarryCurveModel;
import com.quantlink.fin.runtime.carry.CarryCurveModel.ExpiryParams;
import com.quantlink.fin.runtime.carry.CarryCurveModel.Override;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parsed {@code carry} block of a {@code carry_vol} strategy version.
 *
 * <p>The effective parameters of every expiry month live in the version
 * snapshot; the control plane publishes a draft into a new version and the
 * runner swaps this object in place, without touching working orders.</p>
 */
record CarryConfig(String product, String productName, double rate, boolean autoQuote,
                   int quoteQty, int maxPositionPerContract, int minQuotes, int maxSpreadTicks,
                   List<Expiry> expiries) {
    private static final ObjectMapper JSON = new ObjectMapper();

    record Expiry(int expiry, String underlyingId, ExpiryParams params) {
    }

    static CarryConfig parse(String json) {
        JsonNode root;
        try {
            root = json == null || json.isBlank() ? JSON.createObjectNode() : JSON.readTree(json);
        } catch (Exception ex) {
            throw new IllegalArgumentException("carry config is not valid JSON", ex);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("carry config must be a JSON object");
        }
        String product = text(root, "product");
        if (product.isBlank()) {
            throw new IllegalArgumentException("carry requires product");
        }
        String productName = text(root, "productName");
        double rate = root.path("rate").asDouble(0.02);
        boolean autoQuote = root.path("autoQuote").asBoolean(false);
        int quoteQty = root.path("quoteQty").asInt(1);
        int maxPosition = root.path("maxPositionPerContract").asInt(5);
        int minQuotes = root.path("minQuotes").asInt(CarryCurveModel.DEFAULT_MIN_QUOTES);
        int maxSpreadTicks = root.path("maxSpreadTicks")
            .asInt(CarryCurveModel.DEFAULT_MAX_SPREAD_TICKS);
        if (quoteQty <= 0 || maxPosition <= 0 || minQuotes < 1 || maxSpreadTicks < 1) {
            throw new IllegalArgumentException(
                "carry quoteQty/maxPositionPerContract/minQuotes/maxSpreadTicks must be positive");
        }
        if (!Double.isFinite(rate) || rate < 0 || rate > 1) {
            throw new IllegalArgumentException("carry rate must be within [0, 1]");
        }
        JsonNode expiryNodes = root.path("expiries");
        if (!expiryNodes.isArray() || expiryNodes.isEmpty()) {
            throw new IllegalArgumentException("carry requires at least one expiry");
        }
        List<Expiry> expiries = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode node : expiryNodes) {
            int expiry = node.path("expiry").asInt(0);
            String underlyingId = text(node, "underlyingId");
            if (underlyingId.isBlank()) {
                throw new IllegalArgumentException("carry expiry " + expiry + " requires underlyingId");
            }
            CarryCurveModel.estimatedExpiryDate(expiry);
            if (!seen.add(expiry)) {
                throw new IllegalArgumentException("carry expiry listed twice: " + expiry);
            }
            double pivot = bounded(node.path("pivotShiftVolPt").asDouble(0),
                CarryCurveModel.MAX_PIVOT_SHIFT_VOL_PT, "pivotShiftVolPt");
            ExpiryParams params = new ExpiryParams(expiry, pivot,
                overrides(node.path("contracts"), expiry));
            expiries.add(new Expiry(expiry, underlyingId, params));
        }
        return new CarryConfig(product, productName.isBlank() ? product : productName,
            rate, autoQuote, quoteQty, maxPosition, minQuotes, maxSpreadTicks, List.copyOf(expiries));
    }

    private static Map<String, Override> overrides(JsonNode contracts, int expiry) {
        if (contracts.isMissingNode() || contracts.isNull()) return Map.of();
        if (!contracts.isObject()) {
            throw new IllegalArgumentException("carry contracts of expiry " + expiry
                + " must be an object keyed by instrument id");
        }
        Map<String, Override> out = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = contracts.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            JsonNode override = entry.getValue();
            Double theta = override.hasNonNull("thetaVolPt")
                ? bounded(override.get("thetaVolPt").asDouble(),
                    CarryCurveModel.MAX_THETA_VOL_PT, "thetaVolPt") : null;
            Double mult = override.hasNonNull("bandWidthMult")
                ? override.get("bandWidthMult").asDouble() : null;
            if (mult != null && (!Double.isFinite(mult)
                || mult < CarryCurveModel.MIN_BAND_MULT - 1e-9
                || mult > CarryCurveModel.MAX_BAND_MULT + 1e-9)) {
                throw new IllegalArgumentException("carry bandWidthMult of " + entry.getKey()
                    + " must be within [" + CarryCurveModel.MIN_BAND_MULT + ", "
                    + CarryCurveModel.MAX_BAND_MULT + "]");
            }
            out.put(entry.getKey(), new Override(theta, mult));
        }
        return Map.copyOf(out);
    }

    private static double bounded(double value, double limit, String field) {
        if (!Double.isFinite(value) || Math.abs(value) > limit) {
            throw new IllegalArgumentException("carry " + field + " must be within ±" + limit);
        }
        return value;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }
}
