package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Manual adjustments of a chain's quote centre (docs/architecture/33 §5).
 *
 * <p>A trader confirms per-strike IV offsets for one chain; each confirmation is the
 * chain's next revision, stored whole with its reason, its expiry and the batch
 * parameters that generated it. The centre service fetches the latest revision,
 * adds it to the centre it publishes, and reports when its frames carry it and when
 * it expired. This controller validates, stores and forwards; it never applies an
 * offset to a curve (P0: management never computes).</p>
 */
@RestController
public class CentreAdjustmentController {
    static final String EVENT_TYPE = "centre_adjustments";
    /** 3 vol points: the largest offset one strike may carry (33 §7). */
    static final double MAX_OFFSET = 0.03;
    static final Set<String> EXPIRY_KINDS = Set.of("DAY_CLOSE", "PERIOD");
    static final Set<String> RECEIPT_STATES = Set.of("APPLIED", "EXPIRED");
    private static final Pattern CHAIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");
    private static final int MAX_STRIKES = 400;
    private static final int MAX_BATCH_CHARS = 4_000;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CentreAdjustmentMapper mapper;
    private final AuditMapper audit;
    private final MarketDataBroadcaster broadcaster;

    public CentreAdjustmentController(CentreAdjustmentMapper mapper, AuditMapper audit,
                                      MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
        this.audit = audit;
        this.broadcaster = broadcaster;
    }

    /**
     * One confirmed version. {@code offsets}: strike → IV offset as a decimal (0.005 = 0.5 vol
     * point), the whole chain; an empty map resets it. {@code baseRevision}: the revision the
     * trader edited, so two traders never overwrite each other unseen.
     */
    public record ChangeRequest(long baseRevision, Map<String, Double> offsets, Map<String, Object> batch,
                                String expiryKind, String expiryDay, String reason) {
    }

    /** The centre service's receipt for one revision. */
    public record Receipt(String chainId, long revision, String state) {
    }

    /** The revision in force for {@code chainId}, or {@code current: null}. */
    @GetMapping("/api/v1/option-panel/centre-adjustments/{chainId}")
    public Map<String, Object> current(@PathVariable String chainId) {
        chain(chainId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", chainId);
        Map<String, Object> row = mapper.latest(chainId);
        out.put("current", row == null || row.isEmpty() ? null : view(row));
        return out;
    }

    /** The latest revision of every listed chain that has one: what the centre service polls. */
    @GetMapping("/api/v1/option-panel/centre-adjustments")
    public List<Map<String, Object>> currentOfChains(@RequestParam String chains) {
        List<String> ids = new ArrayList<>();
        for (String id : chains.split(",")) {
            if (!id.isBlank()) ids.add(chain(id.trim()));
        }
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 200) throw bad("at most 200 chains");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.latestOfChains(ids)) out.add(view(row));
        return out;
    }

    /** Every version, newest first, with its receipt. */
    @GetMapping("/api/v1/option-panel/centre-adjustments/{chainId}/history")
    public List<Map<String, Object>> history(@PathVariable String chainId,
                                             @RequestParam(defaultValue = "50") int limit) {
        chain(chainId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.history(chainId, Math.max(1, Math.min(500, limit)))) out.add(view(row));
        return out;
    }

    /** Confirms the next version of {@code chainId}. */
    @PutMapping("/api/v1/option-panel/centre-adjustments/{chainId}")
    @Transactional
    public Map<String, Object> change(@PathVariable String chainId, @RequestBody ChangeRequest request,
                                      Authentication authentication) {
        chain(chainId);
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) throw bad("reason is required");
        if (reason.length() > 500) throw bad("reason is longer than 500 characters");
        Map<String, Double> offsets = offsets(request.offsets());
        String kind = request.expiryKind() == null ? "" : request.expiryKind();
        if (!EXPIRY_KINDS.contains(kind)) throw bad("expiryKind must be one of " + EXPIRY_KINDS + ": " + kind);
        LocalDate expiryDay = null;
        if ("DAY_CLOSE".equals(kind)) {
            if (request.expiryDay() == null || request.expiryDay().isBlank()) {
                throw bad("expiryDay is required for DAY_CLOSE");
            }
            try {
                expiryDay = LocalDate.parse(request.expiryDay());
            } catch (DateTimeParseException ex) {
                throw bad("expiryDay is not yyyy-MM-dd: " + request.expiryDay());
            }
        } else if (request.expiryDay() != null && !request.expiryDay().isBlank()) {
            throw bad("expiryDay is only for DAY_CLOSE");
        }
        String batch = request.batch() == null ? null : json(request.batch());
        if (batch != null && batch.length() > MAX_BATCH_CHARS) throw bad("batch is too large");

        Map<String, Object> latest = mapper.latest(chainId);
        long current = latest == null || latest.isEmpty() ? 0 : ((Number) latest.get("revision")).longValue();
        if (request.baseRevision() != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "revision " + current + " of " + chainId
                + " was confirmed meanwhile; reload and redo the change");
        }
        String operator = authentication == null ? "system" : authentication.getName();
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId == null) requestId = "";
        long revision = current + 1;
        try {
            mapper.insert(chainId, revision, json(offsets), batch, kind, expiryDay, reason, operator, requestId,
                current);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "revision " + revision + " of " + chainId
                + " was confirmed meanwhile; reload and redo the change");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chainId", chainId);
        payload.put("revision", revision);
        payload.put("strikes", offsets.size());
        payload.put("expiryKind", kind);
        payload.put("expiryDay", expiryDay == null ? null : expiryDay.toString());
        payload.put("reason", reason);
        audit.insertWithRequest(operator, "CENTRE_ADJUST", chainId, json(payload), requestId);
        broadcast(chainId);
        return Map.of("chainId", chainId, "revision", revision, "strikes", offsets.size());
    }

    /** The centre service's receipt: its frames carry the revision, or it stopped applying it. */
    @PostMapping("/api/v1/centre-runtime/adjustments/ack")
    @Transactional
    public Map<String, Object> receipt(@RequestBody Receipt receipt) {
        chain(receipt.chainId());
        if (receipt.revision() <= 0) throw bad("revision must be positive");
        if (receipt.state() == null || !RECEIPT_STATES.contains(receipt.state())) {
            throw bad("state must be one of " + RECEIPT_STATES + ": " + receipt.state());
        }
        int updated = "APPLIED".equals(receipt.state())
            ? mapper.markApplied(receipt.chainId(), receipt.revision())
            : mapper.markExpired(receipt.chainId(), receipt.revision());
        if (updated > 0) broadcast(receipt.chainId());
        return Map.of("stored", true);
    }

    void broadcast(String chainId) {
        Map<String, Object> event = new LinkedHashMap<>(current(chainId));
        event.put("type", EVENT_TYPE);
        broadcaster.broadcast(json(event));
    }

    /** Validated strikes in ascending order; zero offsets are dropped (not listed means 0). */
    static Map<String, Double> offsets(Map<String, Double> raw) {
        if (raw == null) throw bad("offsets is required (an empty object resets the chain)");
        if (raw.size() > MAX_STRIKES) throw bad("at most " + MAX_STRIKES + " strikes");
        TreeMap<Double, Double> sorted = new TreeMap<>();
        for (Map.Entry<String, Double> entry : raw.entrySet()) {
            double strike;
            try {
                strike = Double.parseDouble(entry.getKey());
            } catch (NumberFormatException ex) {
                throw bad("strike is not a number: " + entry.getKey());
            }
            if (!(strike > 0) || !Double.isFinite(strike)) throw bad("strike must be positive: " + entry.getKey());
            Double offset = entry.getValue();
            if (offset == null || !Double.isFinite(offset) || Math.abs(offset) > MAX_OFFSET + 1e-12) {
                throw bad("offset at " + entry.getKey() + " must be within ±" + MAX_OFFSET + ": " + offset);
            }
            if (sorted.put(strike, offset) != null) throw bad("strike listed twice: " + entry.getKey());
        }
        Map<String, Double> out = new LinkedHashMap<>();
        sorted.forEach((strike, offset) -> {
            if (offset != 0) out.put(strikeKey(strike), offset);
        });
        return out;
    }

    private static String strikeKey(double strike) {
        return strike == Math.rint(strike) ? String.valueOf((long) strike) : String.valueOf(strike);
    }

    private static Map<String, Object> view(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", row.get("chain_id"));
        out.put("revision", ((Number) row.get("revision")).longValue());
        out.put("offsets", parse(row.get("offsets")));
        out.put("batch", parse(row.get("batch")));
        out.put("expiryKind", row.get("expiry_kind"));
        out.put("expiryDay", text(row.get("expiry_day")));
        out.put("reason", row.get("reason"));
        out.put("operator", row.get("operator"));
        out.put("requestId", row.get("request_id"));
        out.put("baseRevision", ((Number) row.get("base_revision")).longValue());
        out.put("submittedAt", text(row.get("submitted_at")));
        out.put("appliedAt", text(row.get("applied_at")));
        out.put("expiredAt", text(row.get("expired_at")));
        out.put("timeoutAt", text(row.get("timeout_at")));
        return out;
    }

    private static String chain(String chainId) {
        if (chainId == null || !CHAIN.matcher(chainId).matches()) throw bad("bad chain: " + chainId);
        return chainId;
    }

    private static Object parse(Object value) {
        if (value == null) return null;
        try {
            return JSON.readValue(String.valueOf(value), Object.class);
        } catch (JsonProcessingException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "stored JSON is not readable");
        }
    }

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "not serializable");
        }
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
