package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.runtime.carry.CarryCurveModel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draft and publish rules of the volatility desk. Pure configuration work:
 * nothing here reads market data or computes prices.
 *
 * <p>A draft is the complete desired override set of one expiry month
 * (month-level pivot shift plus per-contract θ / band multiplier). Publishing
 * merges it into the strategy's effective config as a new version; the runner
 * then hot-loads that version. Publishing never sends an order.</p>
 */
public final class CarryParams {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final Pattern NUMERIC_VERSION = Pattern.compile("^v(\\d+)$");

    private CarryParams() {
    }

    /** Trader override of one contract; a null field means "not overridden". */
    public record Override(Double thetaVolPt, Double bandWidthMult) {
    }

    /** Canonical draft: the JSON has sorted keys, the hash identifies it. */
    public record Draft(int expiry, double pivotShiftVolPt, Map<String, Override> contracts,
                        String json, String hash) {
    }

    /**
     * Validates a draft body. {@code knownInstruments} are the option contracts
     * of the expiry; overrides for anything else are rejected so a draft can
     * never point at a contract the runner does not price.
     */
    public static Draft draft(int expiry, Map<String, Object> body, Set<String> knownInstruments) {
        if (body == null) throw new IllegalArgumentException("draft body is required");
        double pivot = number(body.get("pivotShiftVolPt"), 0);
        if (!Double.isFinite(pivot)
            || Math.abs(pivot) > CarryCurveModel.MAX_PIVOT_SHIFT_VOL_PT) {
            throw new IllegalArgumentException("pivotShiftVolPt must be within ±"
                + CarryCurveModel.MAX_PIVOT_SHIFT_VOL_PT);
        }
        Map<String, Override> contracts = new TreeMap<>();
        Object raw = body.get("contracts");
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String instrumentId = String.valueOf(entry.getKey());
                if (knownInstruments != null) {
                    if (knownInstruments.isEmpty()) {
                        throw new IllegalArgumentException(
                            "no option contracts are known for expiry " + expiry);
                    }
                    if (!knownInstruments.contains(instrumentId)) {
                        throw new IllegalArgumentException(
                            "contract is not in expiry " + expiry + ": " + instrumentId);
                    }
                }
                if (!(entry.getValue() instanceof Map<?, ?> fields)) {
                    throw new IllegalArgumentException("override of " + instrumentId
                        + " must be an object");
                }
                Double theta = fields.containsKey("thetaVolPt")
                    ? number(fields.get("thetaVolPt"), 0) : null;
                Double mult = fields.containsKey("bandWidthMult")
                    ? number(fields.get("bandWidthMult"), 1) : null;
                if (theta != null && (!Double.isFinite(theta)
                    || Math.abs(theta) > CarryCurveModel.MAX_THETA_VOL_PT)) {
                    throw new IllegalArgumentException("thetaVolPt of " + instrumentId
                        + " must be within ±" + CarryCurveModel.MAX_THETA_VOL_PT);
                }
                if (mult != null && (!Double.isFinite(mult)
                    || mult < CarryCurveModel.MIN_BAND_MULT
                    || mult > CarryCurveModel.MAX_BAND_MULT)) {
                    throw new IllegalArgumentException("bandWidthMult of " + instrumentId
                        + " must be within [" + CarryCurveModel.MIN_BAND_MULT + ", "
                        + CarryCurveModel.MAX_BAND_MULT + "]");
                }
                if (theta != null || mult != null) {
                    contracts.put(instrumentId, new Override(theta, mult));
                }
            }
        } else if (raw != null) {
            throw new IllegalArgumentException("contracts must be an object keyed by instrument id");
        }
        return canonical(expiry, pivot, contracts);
    }

    /** Re-reads a stored draft; the hash is recomputed so stale rows cannot match a new draft. */
    public static Draft stored(int expiry, String json) {
        try {
            Map<String, Object> body = json == null || json.isBlank()
                ? Map.of() : JSON.readValue(json, Map.class);
            return draft(expiry, body, null);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("stored draft is not valid JSON", ex);
        }
    }

    /** Merges the draft into the effective config of the strategy's current version. */
    public static String publish(String configJson, Draft draft) {
        return withOverrides(configJson, draft.expiry(), draft.pivotShiftVolPt(), draft.contracts());
    }

    /** Clears every override of one expiry month (back to the model curve). */
    public static String reset(String configJson, int expiry) {
        return withOverrides(configJson, expiry, 0, Map.of());
    }

    /** {@code v1}, {@code v2}, … regardless of any semantic versions stored next to them. */
    public static String nextVersion(Collection<String> existing) {
        int max = 0;
        for (String version : existing) {
            if (version == null) continue;
            Matcher matcher = NUMERIC_VERSION.matcher(version.trim());
            if (matcher.matches()) {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            }
        }
        return "v" + (max + 1);
    }

    static String withOverrides(String configJson, int expiry, double pivotShiftVolPt,
                                Map<String, Override> contracts) {
        try {
            JsonNode parsed = JSON.readTree(configJson == null || configJson.isBlank()
                ? "{}" : configJson);
            if (!(parsed instanceof ObjectNode root)) {
                throw new IllegalArgumentException("current config is not a JSON object");
            }
            JsonNode carryNode = root.get("carry");
            ObjectNode carry = carryNode instanceof ObjectNode object ? object
                : root.putObject("carry");
            JsonNode expiryNodes = carry.get("expiries");
            ArrayNode expiries = expiryNodes instanceof ArrayNode array ? array
                : carry.putArray("expiries");
            ObjectNode expiryNode = null;
            for (JsonNode node : expiries) {
                if (node.path("expiry").asInt() == expiry && node instanceof ObjectNode object) {
                    expiryNode = object;
                }
            }
            if (expiryNode == null) {
                throw new IllegalArgumentException(
                    "expiry is not configured on this strategy: " + expiry);
            }
            expiryNode.put("pivotShiftVolPt", pivotShiftVolPt);
            ObjectNode contractNodes = expiryNode.putObject("contracts");
            contracts.forEach((instrumentId, override) -> {
                ObjectNode node = contractNodes.putObject(instrumentId);
                if (override.thetaVolPt() != null) node.put("thetaVolPt", override.thetaVolPt());
                if (override.bandWidthMult() != null) {
                    node.put("bandWidthMult", override.bandWidthMult());
                }
            });
            return JSON.writeValueAsString(root);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("config is not valid JSON: "
                + ex.getOriginalMessage(), ex);
        }
    }

    private static Draft canonical(int expiry, double pivotShiftVolPt,
                                   Map<String, Override> contracts) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pivotShiftVolPt", pivotShiftVolPt);
        Map<String, Object> contractNodes = new TreeMap<>();
        contracts.forEach((instrumentId, override) -> {
            Map<String, Object> node = new TreeMap<>();
            if (override.thetaVolPt() != null) node.put("thetaVolPt", override.thetaVolPt());
            if (override.bandWidthMult() != null) {
                node.put("bandWidthMult", override.bandWidthMult());
            }
            contractNodes.put(instrumentId, node);
        });
        body.put("contracts", contractNodes);
        try {
            String json = JSON.writeValueAsString(body);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String hash = HexFormat.of().formatHex(
                digest.digest(json.getBytes(StandardCharsets.UTF_8)));
            return new Draft(expiry, pivotShiftVolPt, Map.copyOf(contracts), json, hash);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot canonicalize draft", ex);
        }
    }

    private static double number(Object value, double fallback) {
        if (value == null) return fallback;
        if (value instanceof Number number) return number.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("not a number: " + value);
        }
    }

    /** Reads {@code carry.product} / {@code carry.expiries} of a config without touching the DB. */
    public record CarryBlock(String product, String productName, boolean autoQuote,
                             Map<Integer, String> underlyings) {
    }

    public static CarryBlock carryBlock(String configJson) {
        try {
            JsonNode carry = JSON.readTree(configJson == null || configJson.isBlank()
                ? "{}" : configJson).path("carry");
            Map<Integer, String> underlyings = new LinkedHashMap<>();
            for (JsonNode expiry : carry.path("expiries")) {
                underlyings.put(expiry.path("expiry").asInt(),
                    expiry.path("underlyingId").asText(""));
            }
            return new CarryBlock(carry.path("product").asText(""),
                carry.path("productName").asText(""), carry.path("autoQuote").asBoolean(false),
                underlyings);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("config is not valid JSON: "
                + ex.getOriginalMessage(), ex);
        }
    }

}
