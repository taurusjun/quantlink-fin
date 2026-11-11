package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.control.config.RequestIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Indicator ownership is per strategy: an indicator id embeds the strategy that
 * computes it, and the Agent for that strategy is the only producer.
 *
 * <p>Forking used to copy {@code config_json} verbatim, so the copy kept
 * pointing at the source strategy's indicator ids — including indicators owned
 * by a different Agent/venue. The UI then showed the source strategy's live
 * values while the copy looked frozen. Fork must remap ids to the copies.</p>
 */
public final class StrategyIndicatorRemap {
    private static final Logger log = LoggerFactory.getLogger(StrategyIndicatorRemap.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private StrategyIndicatorRemap() {
    }

    /** Indicator ids referenced by a strategy config, in order. */
    public static List<String> indicatorIds(String configJson) {
        List<String> ids = new ArrayList<>();
        JsonNode config = parse(configJson);
        if (config == null) return ids;
        JsonNode array = config.get("indicators");
        if (array == null || !array.isArray()) return ids;
        for (JsonNode item : array) {
            String id = item.asText("").trim();
            if (!id.isEmpty()) ids.add(id);
        }
        return ids;
    }

    /**
     * Rewrites the {@code indicators} array through {@code mapping}. Ids that
     * are not in the mapping are dropped: they belong to another strategy (or
     * no longer exist), and a copy must never inherit another owner's producer.
     */
    public static String remap(String configJson, Map<String, String> mapping) {
        JsonNode parsed = parse(configJson);
        if (!(parsed instanceof ObjectNode config)) {
            return configJson;
        }
        JsonNode array = config.get("indicators");
        if (array == null || !array.isArray()) {
            return configJson;
        }
        ArrayNode remapped = JSON.createArrayNode();
        for (JsonNode item : array) {
            String oldId = item.asText("").trim();
            String newId = mapping.get(oldId);
            if (newId != null) remapped.add(newId);
        }
        config.set("indicators", remapped);
        return config.toString();
    }

    private static JsonNode parse(String configJson) {
        try {
            return JSON.readTree(configJson == null || configJson.isBlank()
                ? "{}" : configJson);
        } catch (JsonProcessingException ex) {
            log.warn("invalid strategy indicator config requestId={} length={}",
                MDC.get(RequestIdFilter.MDC_KEY),
                configJson == null ? 0 : configJson.length(), ex);
            return null;
        }
    }
}
