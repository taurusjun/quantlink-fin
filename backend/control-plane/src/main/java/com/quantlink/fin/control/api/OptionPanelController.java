package com.quantlink.fin.control.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.OptionPanelMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Receives the option panel snapshots and serves them back.
 *
 * <p>The runtime process computes every price and implied vol; this controller
 * only stores what it sends, forwards it over the market WebSocket and returns
 * stored snapshots. It never derives a value of its own.</p>
 */
@RestController
@RequestMapping("/api/v1/option-panel")
public class OptionPanelController {
    static final String EVENT_TYPE = "option_panel";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final OptionPanelMapper mapper;
    private final MarketDataBroadcaster broadcaster;

    public OptionPanelController(OptionPanelMapper mapper, MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
        this.broadcaster = broadcaster;
    }

    /** Stores one chain snapshot and forwards it unchanged. */
    @PostMapping("/state")
    public Map<String, Object> publish(@RequestBody Map<String, Object> body) {
        String chainId = text(body.get("chainId"));
        if (chainId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chainId is required");
        }
        Object options = body.get("options");
        int contracts = options instanceof List<?> rows ? rows.size() : 0;
        String json;
        String event;
        try {
            json = JSON.writeValueAsString(body);
            Map<String, Object> payload = new LinkedHashMap<>(body);
            payload.put("type", EVENT_TYPE);
            payload.put("ageMs", 0L);
            event = JSON.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "snapshot is not serializable");
        }
        mapper.upsert(chainId, text(body.get("chainId")), integer(body.get("tradingDay")),
            text(body.get("expiryDate")), number(body.get("version")),
            instant(body.get("publishedAt")), json, contracts);
        broadcaster.broadcast(event);
        return Map.of("stored", true, "chainId", chainId, "options", contracts);
    }

    /**
     * The first screen: which chains exist and how old their snapshots are.
     * The frontend uses this before the first WebSocket event arrives.
     */
    @GetMapping
    public List<Map<String, Object>> chains() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.listChains()) {
            Map<String, Object> view = new LinkedHashMap<>(row);
            view.put("ageMs", milliseconds(row.get("age_ms")));
            view.remove("age_ms");
            out.add(view);
        }
        return out;
    }

    /** One chain snapshot exactly as the runtime published it. */
    @GetMapping("/{chainId}")
    public Map<String, Object> chain(@PathVariable String chainId) {
        Map<String, Object> row = mapper.findChain(chainId);
        if (row == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown chain: " + chainId);
        }
        Map<String, Object> out;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> snapshot = JSON.readValue(text(row.get("snapshot")), Map.class);
            out = new LinkedHashMap<>(snapshot);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "stored snapshot is not readable");
        }
        out.put("receivedAt", String.valueOf(row.get("received_at")));
        out.put("ageMs", milliseconds(row.get("age_ms")));
        return out;
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue()
            : value == null ? 0 : Long.parseLong(String.valueOf(value));
    }

    private static long milliseconds(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }

    private static Integer integer(Object value) {
        if (value instanceof Number number) return number.intValue();
        String text = text(value);
        return text.isBlank() ? null : Integer.parseInt(text);
    }

    private static Instant instant(Object value) {
        if (value instanceof Number number) return Instant.ofEpochMilli(number.longValue());
        String text = text(value);
        return text.isBlank() ? Instant.now() : Instant.parse(text);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
