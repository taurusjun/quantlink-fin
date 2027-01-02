package com.quantlink.fin.control.api;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.centre.CentreServiceRegistry;
import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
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
 * parameters that generated it, and is pushed at once to the centre services serving the
 * chain. Every receipt about it is appended as it arrives: the centre service received it,
 * published a frame carrying it (with the values it priced with), it expired or was
 * replaced; each strategy that took a frame carrying it. This controller validates, stores
 * and forwards; it never applies an offset to a curve (P0: management never computes).</p>
 */
@RestController
public class CentreAdjustmentController {
    static final String EVENT_TYPE = "centre_adjustments";
    /** 3 vol points: the largest offset one strike may carry (33 §7). */
    static final double MAX_OFFSET = 0.03;
    static final Set<String> EXPIRY_KINDS = Set.of("DAY_CLOSE", "PERIOD");
    /** What the centre service reports; the other stages come from strategies and the control plane. */
    static final Set<String> SERVICE_STAGES = Set.of("RECEIVED", "APPLIED", "EXPIRED", "REPLACED", "REJECTED");
    static final Set<String> VALUE_KINDS = Set.of("FIRST", "LAST");
    static final String PUSH_TYPE = "centre_adjustment";
    static final String CONTROL_PLANE = "control-plane";
    /** A strategy that reported within this many seconds is running (it reports every 2 s). */
    static final int RUNNING_WITHIN_S = 10;
    private static final Pattern SOURCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    private static final Pattern CHAIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");
    private static final int MAX_STRIKES = 400;
    private static final int MAX_BATCH_CHARS = 4_000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(CentreAdjustmentController.class);

    private final CentreAdjustmentMapper mapper;
    private final AuditMapper audit;
    private final MarketDataBroadcaster broadcaster;
    private final CentreServiceRegistry services;

    public CentreAdjustmentController(CentreAdjustmentMapper mapper, AuditMapper audit,
                                      MarketDataBroadcaster broadcaster, CentreServiceRegistry services) {
        this.mapper = mapper;
        this.audit = audit;
        this.broadcaster = broadcaster;
        this.services = services;
    }

    /**
     * One confirmed version. {@code offsets}: strike → IV offset as a decimal (0.005 = 0.5 vol
     * point), the whole chain; an empty map resets it. {@code baseRevision}: the revision the
     * trader's draft started from, so two traders never overwrite each other unseen.
     */
    public record ChangeRequest(long baseRevision, Map<String, Double> offsets, Map<String, Object> batch,
                                String expiryKind, String expiryDay, String reason) {
    }

    /** One strike as the centre service priced it: IVs as decimals. */
    public record ValueRow(double strike, double forward, double centreRaw, double offset, double centreAdjusted,
                           double thetaC) {
    }

    /**
     * The centre service's receipt for one revision. {@code frameSeq}/{@code frameTime} (epoch ms):
     * the frame it is about; {@code valuesKind} with {@code values}: the numbers of that frame.
     */
    public record Receipt(String chainId, long revision, String stage, String source, Long frameSeq,
                          Long frameTime, String detail, String valuesKind, List<ValueRow> values) {
    }

    /**
     * The latest revision of {@code chainId} with its receipts ({@code current: null} when never
     * adjusted), the strategies trading the chain with the revision each took, and whether a
     * centre service serving it is online.
     */
    @GetMapping("/api/v1/option-panel/centre-adjustments/{chainId}")
    public Map<String, Object> current(@PathVariable String chainId) {
        chain(chainId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", chainId);
        Map<String, Object> row = mapper.latest(chainId);
        out.put("current", row == null || row.isEmpty() ? null : withEvents(chainId, List.of(row)).get(0));
        List<Map<String, Object>> strategies = new ArrayList<>();
        for (Map<String, Object> strategy : mapper.strategiesOfChain(chainId, RUNNING_WITHIN_S)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("strategyId", strategy.get("strategy_id"));
            item.put("revision", ((Number) strategy.get("revision")).longValue());
            item.put("reportedAt", text(strategy.get("reported_at")));
            strategies.add(item);
        }
        out.put("strategies", strategies);
        out.put("service", services.status(chainId, System.currentTimeMillis()));
        return out;
    }

    /** Every version, newest first, each with its receipts; two queries. */
    @GetMapping("/api/v1/option-panel/centre-adjustments/{chainId}/history")
    public List<Map<String, Object>> history(@PathVariable String chainId,
                                             @RequestParam(defaultValue = "50") int limit) {
        chain(chainId);
        return withEvents(chainId, mapper.history(chainId, Math.max(1, Math.min(500, limit))));
    }

    /** The values the centre service priced {@code revision} with: its first and last frame. */
    @GetMapping("/api/v1/option-panel/centre-adjustments/{chainId}/{revision}/values")
    public List<Map<String, Object>> values(@PathVariable String chainId, @PathVariable long revision) {
        chain(chainId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.valuesOf(chainId, revision)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", row.get("kind"));
            item.put("frameSeq", ((Number) row.get("frame_seq")).longValue());
            item.put("frameTime", text(row.get("frame_time")));
            item.put("strike", row.get("strike"));
            item.put("forward", row.get("forward"));
            item.put("centreRaw", row.get("centre_raw"));
            item.put("offset", row.get("offset_iv"));
            item.put("centreAdjusted", row.get("centre_adjusted"));
            item.put("thetaC", row.get("theta_c"));
            out.add(item);
        }
        return out;
    }

    /** What a centre service gets when it connects: the latest version of each of its chains. */
    public String snapshot(List<String> chainIds) {
        List<Map<String, Object>> adjustments = new ArrayList<>();
        if (!chainIds.isEmpty()) {
            for (Map<String, Object> row : mapper.latestOfChains(chainIds)) adjustments.add(view(row));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "snapshot");
        out.put("adjustments", adjustments);
        return json(out);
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
        mapper.supersedeUnapplied(chainId, revision);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chainId", chainId);
        payload.put("revision", revision);
        payload.put("strikes", offsets.size());
        payload.put("expiryKind", kind);
        payload.put("expiryDay", expiryDay == null ? null : expiryDay.toString());
        payload.put("reason", reason);
        audit.insertWithRequest(operator, "CENTRE_ADJUST", chainId, json(payload), requestId);
        afterCommit(() -> {
            pushToServices(chainId);
            broadcast(chainId);
        });
        return Map.of("chainId", chainId, "revision", revision, "strikes", offsets.size());
    }

    /** The centre service's receipt; a retried one is stored once. */
    @PostMapping("/api/v1/centre-runtime/adjustments/receipts")
    @Transactional
    public Map<String, Object> receipt(@RequestBody Receipt receipt) {
        chain(receipt.chainId());
        if (receipt.revision() <= 0) throw bad("revision must be positive");
        if (receipt.stage() == null || !SERVICE_STAGES.contains(receipt.stage())) {
            throw bad("stage must be one of " + SERVICE_STAGES + ": " + receipt.stage());
        }
        String source = source(receipt.source());
        String detail = receipt.detail() == null ? null
            : receipt.detail().substring(0, Math.min(500, receipt.detail().length()));
        Instant frameTime = receipt.frameTime() == null ? null : Instant.ofEpochMilli(receipt.frameTime());
        boolean stored = mapper.insertEvent(receipt.chainId(), receipt.revision(), receipt.stage(), source,
            receipt.frameSeq(), frameTime, detail) > 0;
        if (receipt.values() != null && !receipt.values().isEmpty()) {
            if (receipt.valuesKind() == null || !VALUE_KINDS.contains(receipt.valuesKind())) {
                throw bad("valuesKind must be one of " + VALUE_KINDS + ": " + receipt.valuesKind());
            }
            if (receipt.frameSeq() == null || frameTime == null) throw bad("values need frameSeq and frameTime");
            if (receipt.values().size() > MAX_STRIKES) throw bad("at most " + MAX_STRIKES + " value rows");
            List<Map<String, Object>> rows = new ArrayList<>();
            for (ValueRow value : receipt.values()) rows.add(valueRow(value));
            mapper.insertValues(receipt.chainId(), receipt.revision(), receipt.valuesKind(), receipt.frameSeq(),
                frameTime, rows);
        }
        if (stored) afterCommit(() -> broadcast(receipt.chainId()));
        return Map.of("stored", stored);
    }

    /**
     * A strategy prices {@code chainId} with a frame carrying {@code revision}; from its status
     * report (docs/architecture/33 §5.2). @return true when this was news
     */
    public boolean strategyApplied(String chainId, long revision, String strategyId, Long frameSeq,
                                   Long frameTimeMs) {
        if (revision <= 0 || chainId == null || !CHAIN.matcher(chainId).matches()) return false;
        boolean stored = mapper.insertEvent(chainId, revision, "STRATEGY_APPLIED", source(strategyId), frameSeq,
            frameTimeMs == null ? null : Instant.ofEpochMilli(frameTimeMs), null) > 0;
        if (stored) afterCommit(() -> broadcast(chainId));
        return stored;
    }

    /** The control plane's own receipt: not applied in time. @return true when this was news */
    boolean timedOut(String chainId, long revision, int seconds) {
        boolean stored = mapper.insertEvent(chainId, revision, "TIMEOUT", CONTROL_PLANE, null, null,
            "not applied within " + seconds + "s") > 0;
        if (stored) broadcast(chainId);
        return stored;
    }

    /** Pushes the chain's latest version to the centre services serving it. */
    void pushToServices(String chainId) {
        Map<String, Object> row = mapper.latest(chainId);
        if (row == null || row.isEmpty()) return;
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", PUSH_TYPE);
        message.put("adjustment", view(row));
        int reached = services.push(chainId, json(message));
        if (reached == 0) {
            log.warn("[centre-adjust] no centre service connected for {}; revision {} waits for one to connect",
                chainId, row.get("revision"), QuantLinkLog.event("fin.control.system.centre_adjustment_controller"));
        }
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
        return out;
    }

    /** The versions with their receipts, read in one query. */
    private List<Map<String, Object>> withEvents(String chainId, List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        List<Long> revisions = new ArrayList<>();
        for (Map<String, Object> row : rows) revisions.add(((Number) row.get("revision")).longValue());
        Map<Long, List<Map<String, Object>>> events = new HashMap<>();
        for (Map<String, Object> event : mapper.eventsOf(chainId, revisions)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("stage", event.get("stage"));
            item.put("source", event.get("source"));
            item.put("frameSeq", event.get("frame_seq") == null ? null : ((Number) event.get("frame_seq")).longValue());
            item.put("frameTime", text(event.get("frame_time")));
            item.put("detail", event.get("detail"));
            item.put("at", text(event.get("at")));
            events.computeIfAbsent(((Number) event.get("revision")).longValue(), key -> new ArrayList<>()).add(item);
        }
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = view(row);
            item.put("events", events.getOrDefault((Long) item.get("revision"), List.of()));
            out.add(item);
        }
        return out;
    }

    private static Map<String, Object> valueRow(ValueRow value) {
        double[] numbers = {value.strike(), value.forward(), value.centreRaw(), value.offset(),
            value.centreAdjusted(), value.thetaC()};
        for (double number : numbers) {
            if (!Double.isFinite(number)) throw bad("value rows must be finite");
        }
        if (!(value.strike() > 0) || !(value.forward() > 0)) throw bad("strike and forward must be positive");
        Map<String, Object> row = new HashMap<>();
        row.put("strike", value.strike());
        row.put("forward", value.forward());
        row.put("centreRaw", value.centreRaw());
        row.put("offset", value.offset());
        row.put("centreAdjusted", value.centreAdjusted());
        row.put("thetaC", value.thetaC());
        return row;
    }

    /** Runs {@code action} once the transaction commits, or now outside one. */
    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private static String source(String source) {
        if (source == null || !SOURCE.matcher(source).matches()) throw bad("bad source: " + source);
        return source;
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
