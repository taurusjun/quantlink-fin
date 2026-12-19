package com.quantlink.fin.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Rejects a strategy config that the runner cannot start.
 *
 * <p>The runner validates the same fields in {@code StrategyFactory}, but only
 * when a deployment starts — by then the strategy is already marked FAILED.
 * Validating when a version is saved (and when a deployment is created) turns
 * that into a 400 with an actionable message.</p>
 *
 * <p>Rules mirror the runner exactly; do not add optional-field checks here or
 * the management plane will reject configs the runner accepts.</p>
 */
public final class StrategyConfigValidator {
    private static final ObjectMapper JSON = new ObjectMapper();

    private StrategyConfigValidator() {
    }

    public static void validate(String strategyType, String configJson) {
        if (strategyType == null || strategyType.isBlank()) return;
        JsonNode config = parse(configJson);
        switch (strategyType) {
            case "option_quoting" -> {
                requireText(config, "optionId");
                if (text(config, "underlying").isBlank()
                    && text(config, "underlyingId").isBlank()) {
                    throw new IllegalArgumentException(
                        "option_quoting requires underlying or underlyingId");
                }
            }
            case "futures_pair" -> {
                String leg1 = text(config, "leg1");
                String leg2 = text(config, "leg2");
                if (leg1.isBlank() || leg2.isBlank() || leg1.equals(leg2)) {
                    throw new IllegalArgumentException(
                        "futures_pair requires two distinct legs: leg1=" + leg1 + " leg2=" + leg2);
                }
            }
            case "simple_hedging" -> requireText(config, "hedgeInstrumentId");
            case "vol_reversion" -> {
                JsonNode chains = config.path("volReversion").path("chains");
                if (!chains.isArray() || chains.isEmpty()) {
                    throw new IllegalArgumentException("vol_reversion requires volReversion.chains");
                }
                for (JsonNode chain : chains) {
                    if (text(chain, "underlying").isBlank()) {
                        throw new IllegalArgumentException(
                            "vol_reversion chain requires underlying (the same-month futures)");
                    }
                }
            }
            default -> {
                // Unknown types are the runner's decision (it rejects them on start).
            }
        }
    }

    private static JsonNode parse(String configJson) {
        try {
            JsonNode node = JSON.readTree(configJson == null || configJson.isBlank()
                ? "{}" : configJson);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("config must be a JSON object");
            }
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalArgumentException("config is not valid JSON: "
                + ex.getOriginalMessage(), ex);
        }
    }

    private static void requireText(JsonNode config, String field) {
        if (text(config, field).isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    private static String text(JsonNode config, String field) {
        JsonNode value = config.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }
}
