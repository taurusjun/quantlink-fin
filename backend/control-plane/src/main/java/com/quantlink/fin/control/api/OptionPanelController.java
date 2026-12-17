package com.quantlink.fin.control.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.OptionPanelMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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

    /**
     * Keeps the backup copy of a chain's quote centre. The runtime owns the
     * state and its file; this only stores the JSON as sent, so a new host or a
     * lost disk can start from it. {@code algorithm} and {@code savedAt} are
     * read to label the row, nothing else in the state is.
     */
    @PutMapping("/center-state/{chainId}")
    public Map<String, Object> backupCenter(@PathVariable String chainId, @RequestBody Map<String, Object> state) {
        String algorithm = text(state.get("algorithm"));
        if (algorithm.isBlank() || !(state.get("savedAt") instanceof Number savedAt)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "algorithm and savedAt are required");
        }
        String json;
        try {
            json = JSON.writeValueAsString(state);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "state is not serializable");
        }
        int stored = mapper.upsertCenterState(chainId, algorithm, Instant.ofEpochMilli(savedAt.longValue()), json);
        // zero rows: a newer copy is already there, which is not an error
        return Map.of("stored", stored > 0, "chainId", chainId);
    }

    /** The backup copy of a chain's quote centre, exactly as the runtime stored it. */
    @GetMapping("/center-state/{chainId}")
    public Map<String, Object> centerState(@PathVariable String chainId) {
        String json = mapper.findCenterState(chainId);
        if (json == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no centre state for " + chainId);
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> state = JSON.readValue(json, Map.class);
            return state;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "stored centre state is not readable");
        }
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
