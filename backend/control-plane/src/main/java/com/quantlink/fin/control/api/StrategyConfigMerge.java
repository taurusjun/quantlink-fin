package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Builds a full version snapshot from the current effective config plus the
 * submitted patch.
 *
 * <p>The version row is the single source of truth for what a deployment runs,
 * so it must be complete: a partial patch (for example only {@code optionId})
 * is merged onto the current config instead of being stored on its own.</p>
 */
public final class StrategyConfigMerge {
    private static final ObjectMapper JSON = new ObjectMapper();

    private StrategyConfigMerge() {
    }

    public static String merge(String baseJson, String patchJson) {
        try {
            String base = baseJson == null || baseJson.isBlank() ? "{}" : baseJson;
            JsonNode baseNode = JSON.readTree(base);
            JsonNode patchNode = JSON.readTree(patchJson == null ? "{}" : patchJson);
            if (!(baseNode instanceof ObjectNode baseObject)) {
                throw new IllegalArgumentException("current config is not a JSON object");
            }
            if (patchNode == null || !patchNode.isObject()) {
                throw new IllegalArgumentException("config must be a JSON object");
            }
            ObjectNode merged = baseObject.deepCopy();
            merged.setAll((ObjectNode) patchNode);
            return JSON.writeValueAsString(merged);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("config is not valid JSON: "
                + ex.getOriginalMessage(), ex);
        }
    }
}
