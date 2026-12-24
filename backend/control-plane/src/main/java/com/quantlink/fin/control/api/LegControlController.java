package com.quantlink.fin.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.config.RequestIdFilter;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.LegControlMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.slf4j.MDC;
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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Per-contract controls of a strategy (docs/architecture/33 §3).
 *
 * <p>A trader changes the mode, the lots or the band multiplier of one or more
 * option contracts; the change is one revision, stored with its before and
 * after values and its reason. The strategy fetches the controls in force,
 * applies them on its own thread and reports which revision it fetched, which
 * it applied and which contracts it rejected. This controller validates, stores
 * and forwards; it derives nothing (P0: management never computes).</p>
 */
@RestController
public class LegControlController {
    static final String EVENT_TYPE = "leg_controls";
    static final Set<String> MODES = Set.of("ACTIVE", "CLOSE_ONLY", "HALT", "FLATTEN");
    private static final Pattern INSTRUMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,63}");
    private static final int MAX_CHANGES = 200;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final LegControlMapper mapper;
    private final AuditMapper audit;
    private final MarketDataBroadcaster broadcaster;
    private final CentreAdjustmentController centreAdjustments;

    public LegControlController(LegControlMapper mapper, AuditMapper audit, MarketDataBroadcaster broadcaster,
                                CentreAdjustmentController centreAdjustments) {
        this.centreAdjustments = centreAdjustments;
        this.mapper = mapper;
        this.audit = audit;
        this.broadcaster = broadcaster;
    }

    /** One contract's requested controls; null lots mean the strategy version's default. */
    public record Change(String instrumentId, String mode, Integer maxLots, Integer lotQty, Double thetaMult) {
    }

    public record ChangeRequest(String reason, List<Change> changes) {
    }

    public record Rejection(long revision, String instrumentId, String reason) {
    }

    /** The centre frame a strategy prices one chain with: its adjustment revision, sequence and time (epoch ms). */
    public record CentreUse(String chainId, long adjustRevision, Long frameSeq, Long frameTime) {
    }

    /** What the strategy reports from its state thread. */
    public record FillIv(String accountId, String tradeId, long clientOrderId, double iv) {}

    public record Receipt(String strategyId, String orsId, List<String> chains, long fetchedRevision,
                          long appliedRevision, List<Rejection> rejected, List<Map<String, Object>> legs,
                          List<CentreUse> centres, List<Map<String, Object>> pnl, List<FillIv> fills) {
    }

    /** The controls in force, the strategy's last receipt and its per-contract status. */
    @GetMapping("/api/v1/strategies/{strategyId}/leg-controls")
    public Map<String, Object> controls(@PathVariable String strategyId) {
        Map<String, Object> state = mapper.findState(strategyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("strategyId", strategyId);
        out.put("revision", state == null ? 0L : state.get("revision"));
        out.put("fetchedRevision", state == null ? 0L : state.get("fetched_revision"));
        out.put("appliedRevision", state == null ? 0L : state.get("applied_revision"));
        out.put("reportedAt", state == null ? null : String.valueOf(state.get("reported_at")));
        out.put("orsId", state == null ? null : state.get("ors_id"));
        out.put("chains", state == null ? List.of() : split(state.get("chains")));
        out.put("orders", mapper.deskOrders(strategyId));
        out.put("legs", state == null ? List.of() : parse(state.get("legs")));
        out.put("pnl", state == null ? List.of() : parse(state.get("pnl")));
        List<Map<String, Object>> controls = new ArrayList<>();
        for (Map<String, Object> row : mapper.listControls(strategyId)) controls.add(control(row));
        out.put("controls", controls);
        return out;
    }

    /** Strategies that trade {@code chain}, from their own receipts. */
    @GetMapping("/api/v1/leg-controls")
    public List<Map<String, Object>> strategiesOfChain(@RequestParam String chain) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.statesOfChain(chain)) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("strategyId", row.get("strategy_id"));
            view.put("revision", row.get("revision"));
            view.put("appliedRevision", row.get("applied_revision"));
            view.put("reportedAt", String.valueOf(row.get("reported_at")));
            out.add(view);
        }
        return out;
    }

    /** Every change, newest first, with its receipt. */
    @GetMapping("/api/v1/strategies/{strategyId}/leg-controls/history")
    public List<Map<String, Object>> history(@PathVariable String strategyId,
                                             @RequestParam(required = false) String instrumentId,
                                             @RequestParam(defaultValue = "100") int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : mapper.history(strategyId, blankToNull(instrumentId),
            Math.max(1, Math.min(1_000, limit)))) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", row.get("id"));
            view.put("revision", row.get("revision"));
            view.put("instrumentId", row.get("instrument_id"));
            view.put("before", parse(row.get("before_value")));
            view.put("after", parse(row.get("after_value")));
            view.put("reason", row.get("reason"));
            view.put("operator", row.get("operator"));
            view.put("requestId", row.get("request_id"));
            view.put("submittedAt", text(row.get("submitted_at")));
            view.put("receivedAt", text(row.get("received_at")));
            view.put("appliedAt", text(row.get("applied_at")));
            view.put("rejectedReason", row.get("rejected_reason"));
            view.put("timeoutAt", text(row.get("timeout_at")));
            out.add(view);
        }
        return out;
    }

    /** One revision: every listed contract changes together. */
    @PutMapping("/api/v1/strategies/{strategyId}/leg-controls")
    @Transactional
    public Map<String, Object> change(@PathVariable String strategyId, @RequestBody ChangeRequest request,
                                      Authentication authentication) {
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) throw bad("reason is required");
        if (reason.length() > 500) throw bad("reason is longer than 500 characters");
        List<Change> changes = request.changes() == null ? List.of() : request.changes();
        if (changes.isEmpty()) throw bad("changes is empty");
        if (changes.size() > MAX_CHANGES) throw bad("at most " + MAX_CHANGES + " contracts per change");
        Set<String> seen = new HashSet<>();
        for (Change change : changes) {
            validate(change);
            if (!seen.add(change.instrumentId())) throw bad("contract listed twice: " + change.instrumentId());
        }
        String operator = authentication == null ? "system" : authentication.getName();
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId == null) requestId = "";
        long revision = mapper.nextRevision(strategyId);
        List<Map<String, Object>> written = new ArrayList<>();
        for (Change change : changes) {
            Map<String, Object> current = mapper.findControl(strategyId, change.instrumentId());
            double thetaMult = change.thetaMult() == null ? 1.0 : change.thetaMult();
            mapper.upsertControl(strategyId, change.instrumentId(), change.mode(), change.maxLots(),
                change.lotQty(), thetaMult, revision, reason, operator);
            Map<String, Object> after = value(change.mode(), change.maxLots(), change.lotQty(), thetaMult);
            mapper.insertHistory(strategyId, revision, change.instrumentId(),
                current == null || current.isEmpty() ? null : json(value(String.valueOf(current.get("mode")),
                    integer(current.get("max_lots")), integer(current.get("lot_qty")),
                    ((Number) current.get("theta_mult")).doubleValue())),
                json(after), reason, operator, requestId);
            Map<String, Object> entry = new LinkedHashMap<>(after);
            entry.put("instrumentId", change.instrumentId());
            written.add(entry);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("revision", revision);
        payload.put("reason", reason);
        payload.put("changes", written);
        audit.insertWithRequest(operator, "LEG_CONTROL_CHANGE", strategyId, json(payload), requestId);
        broadcast(strategyId);
        return Map.of("strategyId", strategyId, "revision", revision, "changes", written.size());
    }

    /** The strategy's receipt: what it fetched, applied and rejected, and its per-contract status. */
    @PostMapping("/api/v1/strategy-runtime/leg-controls/ack")
    @Transactional
    public Map<String, Object> receipt(@RequestBody Receipt receipt) {
        if (receipt.strategyId() == null || receipt.strategyId().isBlank()) throw bad("strategyId is required");
        if (receipt.appliedRevision() > receipt.fetchedRevision()) {
            throw bad("appliedRevision is ahead of fetchedRevision");
        }
        List<String> chains = receipt.chains() == null ? List.of() : receipt.chains();
        for (String chain : chains) {
            if (chain == null || chain.contains(",") || !INSTRUMENT.matcher(chain).matches()) {
                throw bad("bad chain: " + chain);
            }
        }
        String strategyId = receipt.strategyId();
        if (receipt.fills() != null && !receipt.fills().isEmpty()) {
            for (FillIv fill : receipt.fills()) {
                mapper.recordFill(strategyId, fill.accountId(), fill.clientOrderId(), fill.tradeId(), fill.iv());
            }
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        broadcaster.broadcast(json(Map.of("type", "fill_iv", "strategyId", strategyId)));
                    }
                });
        }
        mapper.report(strategyId, receipt.fetchedRevision(), receipt.appliedRevision(), receipt.orsId(),
            String.join(",", chains), json(receipt.legs() == null ? List.of() : receipt.legs()),
            json(receipt.pnl() == null ? List.of() : receipt.pnl()));
        if (receipt.rejected() != null) {
            for (Rejection rejection : receipt.rejected()) {
                mapper.markRejected(strategyId, rejection.revision(), rejection.instrumentId(),
                    rejection.reason() == null ? "rejected" : rejection.reason());
            }
        }
        mapper.markReceived(strategyId, receipt.fetchedRevision());
        mapper.markApplied(strategyId, receipt.appliedRevision());
        if (receipt.centres() != null) {
            // the centre adjustment each chain is priced with: a receipt of that adjustment (33 §5.2)
            for (CentreUse use : receipt.centres()) {
                if (use == null || !chains.contains(use.chainId())) continue;
                centreAdjustments.strategyApplied(use.chainId(), use.adjustRevision(), strategyId, use.frameSeq(),
                    use.frameTime());
            }
        }
        broadcast(strategyId);
        return Map.of("stored", true);
    }

    private void broadcast(String strategyId) {
        Map<String, Object> event = new LinkedHashMap<>(controls(strategyId));
        event.put("type", EVENT_TYPE);
        broadcaster.broadcast(json(event));
    }

    static void validate(Change change) {
        if (change.instrumentId() == null || !INSTRUMENT.matcher(change.instrumentId()).matches()) {
            throw bad("bad instrumentId: " + change.instrumentId());
        }
        if (change.mode() == null || !MODES.contains(change.mode())) {
            throw bad("mode must be one of " + MODES + ": " + change.mode());
        }
        if (change.maxLots() != null && (change.maxLots() < 0 || change.maxLots() > 1_000)) {
            throw bad("maxLots must be 0..1000: " + change.maxLots());
        }
        if (change.lotQty() != null && (change.lotQty() < 1 || change.lotQty() > 1_000)) {
            throw bad("lotQty must be 1..1000: " + change.lotQty());
        }
        if (change.thetaMult() != null
            && !(Double.isFinite(change.thetaMult()) && change.thetaMult() > 0 && change.thetaMult() <= 10)) {
            throw bad("thetaMult must be in (0, 10]: " + change.thetaMult());
        }
    }

    private static Map<String, Object> value(String mode, Integer maxLots, Integer lotQty, double thetaMult) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode);
        out.put("maxLots", maxLots);
        out.put("lotQty", lotQty);
        out.put("thetaMult", thetaMult);
        return out;
    }

    private static Map<String, Object> control(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("instrumentId", row.get("instrument_id"));
        out.put("mode", row.get("mode"));
        out.put("maxLots", integer(row.get("max_lots")));
        out.put("lotQty", integer(row.get("lot_qty")));
        out.put("thetaMult", ((Number) row.get("theta_mult")).doubleValue());
        out.put("revision", ((Number) row.get("revision")).longValue());
        out.put("reason", row.get("reason"));
        out.put("operator", row.get("operator"));
        out.put("updatedAt", text(row.get("updated_at")));
        return out;
    }

    private static Integer integer(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static List<String> split(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        return text.isBlank() ? List.of() : List.of(text.split(","));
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

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
