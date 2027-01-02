package com.quantlink.fin.runner.centre;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.center.CenterBand;
import com.quantlink.fin.runtime.panel.center.StrikeOffsets;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The centre service's side of the manual adjustments (docs/architecture/33 §5.2).
 *
 * <p>A version arrives pushed by the control plane, or in the snapshot it sends on every
 * (re)connect: it is saved to the local file first, then handed to the centre, and a RECEIVED
 * receipt goes back. The first frame carrying it sends APPLIED with the values that frame priced
 * with; when it goes out of force the last frame's values go back with EXPIRED or REPLACED.
 * Receipts wait in order and are retried until the control plane takes them, so an outage only
 * delays them.</p>
 *
 * <p>{@link #offer} and {@link #flush} run on the adjustment thread; {@link #published} on the
 * centre thread. Never on the centre's own minute work: the control plane may be slow or down,
 * and then the local copies stay in force.</p>
 */
public final class CentreAdjustments {
    private static final Logger log = LoggerFactory.getLogger(CentreAdjustments.class);

    /** Where the adjustments are applied: the centre engine. */
    public interface Target {
        List<String> chainIds();

        long adjustRevision(String chainId);

        /** @return true when adopted (newer than the one held) */
        boolean setAdjustment(CentreAdjustment adjustment);

        /** Adjustments that went out of force since the last call, chain → revision, each once. */
        Map<String, Long> newlyExpiredAdjustments();
    }

    /** The control plane's receipt endpoint. */
    public interface Receipts {
        /** @return the HTTP status, 0 when the control plane was not reached */
        int send(String json);
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    /** Receipts kept while the control plane is down; the oldest go first when it is full. */
    private static final int MAX_PENDING = 2_000;

    private final CentreAdjustmentFiles files;
    private final Receipts receipts;
    private final String serviceId;
    private final Deque<String> pending = new ArrayDeque<>();
    /** The last frame published per chain that carried an adjustment, and its revision. */
    private final Map<String, CentreFrame> lastAdjusted = new HashMap<>();
    /** The revision whose APPLIED receipt is queued, per chain. */
    private final Map<String, Long> applied = new HashMap<>();
    private Target restored;
    private boolean sendWarned;

    public CentreAdjustments(CentreAdjustmentFiles files, Receipts receipts, String serviceId) {
        this.files = files;
        this.receipts = receipts;
        this.serviceId = serviceId;
    }

    /** Loads the local copies into {@code target}; at start and after a chain roll. */
    public synchronized void restore(Target target) {
        restored = target;
        for (String chainId : target.chainIds()) {
            try {
                CentreAdjustment saved = files.load(chainId);
                if (saved != null && target.setAdjustment(saved)) {
                    log.info("[centre] adjustment of {} revision {} restored from {}", chainId, saved.revision(), files.file(chainId), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
                }
            } catch (IOException | RuntimeException ex) {
                log.warn("[centre] adjustment file of {} unreadable: {}; waiting for the control plane's copy", chainId, ex.getMessage(), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
            }
        }
    }

    /**
     * A version from the control plane. Saved locally before it is used, so a restart without
     * the control plane still has it.
     *
     * @return true when it was adopted and the frames should go out now
     */
    public synchronized boolean offer(JsonNode node, Target target) {
        if (target != restored) restore(target);
        String chainId = node.path("chainId").asText("");
        long revision = node.path("revision").asLong(0);
        CentreAdjustment adjustment;
        try {
            adjustment = CentreAdjustment.parse(node);
        } catch (RuntimeException ex) {
            log.warn("[centre] adjustment of {} revision {} unreadable: {}", chainId, revision, ex.getMessage(), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
            if (!chainId.isEmpty() && revision > 0) queue(receipt(chainId, revision, "REJECTED", null, ex.getMessage()));
            return false;
        }
        long held = target.adjustRevision(chainId);
        if (revision < held) return false;
        if (revision == held) {
            // the snapshot of a reconnect repeats what is held: the receipt may not have arrived
            queue(receipt(chainId, revision, "RECEIVED", null, null));
            return false;
        }
        try {
            files.save(adjustment);
        } catch (IOException ex) {
            // held in memory regardless; the next version or the next start writes it again
            log.warn("[centre] adjustment of {} revision {} not saved locally: {}", chainId, revision, ex.getMessage(), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
        }
        if (!target.setAdjustment(adjustment)) return false;
        queue(receipt(chainId, revision, "RECEIVED", null, null));
        String expiryLabel = adjustment.expiryDay() == null ? "" : " " + adjustment.expiryDay();
        log.info("[centre] adjustment of {} revision {} in force ({} strikes, {}{})", chainId, revision, adjustment.offsets().size(), adjustment.kind(), expiryLabel, QuantLinkLog.event("fin.runner.system.centre_adjustments"));
        return true;
    }

    /**
     * The centre thread published {@code frame}. The first frame carrying a revision reports
     * APPLIED with its values; the first one no longer carrying it reports the last values with
     * EXPIRED (no adjustment now) or REPLACED (a newer one).
     */
    public synchronized void published(CentreFrame frame) {
        String chainId = frame.chainId();
        long revision = frame.adjustRevision();
        CentreFrame before = lastAdjusted.get(chainId);
        if (before != null && before.adjustRevision() != revision) {
            queue(receipt(chainId, before.adjustRevision(), revision == 0 ? "EXPIRED" : "REPLACED", before, null));
            lastAdjusted.remove(chainId);
        }
        if (revision <= 0 || frame.view() == null) return;
        lastAdjusted.put(chainId, frame);
        if (applied.getOrDefault(chainId, 0L) == revision) return;
        applied.put(chainId, revision);
        queue(receipt(chainId, revision, "APPLIED", frame, null));
    }

    /** Sends the waiting receipts in order; stops at the first the control plane did not take. */
    public synchronized void flush(Target target) {
        if (target == restored) {
            // gone out of force while no frame of this process carried it (restored from the file)
            target.newlyExpiredAdjustments().forEach((chainId, revision) -> {
                if (!lastAdjusted.containsKey(chainId)) queue(receipt(chainId, revision, "EXPIRED", null, null));
            });
        }
        while (!pending.isEmpty()) {
            int status = receipts.send(pending.peekFirst());
            if (status >= 400 && status < 500) {
                // refused as malformed: retrying cannot help, and it must not hold back the rest
                log.warn("[centre] adjustment receipt refused (HTTP {}): {}", status, pending.pollFirst(), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
                continue;
            }
            if (status < 200 || status >= 300) {
                if (!sendWarned) {
                    log.warn("[centre] {} adjustment receipts wait for the control plane", pending.size(), QuantLinkLog.event("fin.runner.system.centre_adjustments"));
                    sendWarned = true;
                }
                return;
            }
            pending.pollFirst();
        }
        if (sendWarned) log.info("[centre] adjustment receipts delivered", QuantLinkLog.event("fin.runner.system.centre_adjustments"));
        sendWarned = false;
    }

    synchronized int pendingReceipts() {
        return pending.size();
    }

    private void queue(String receipt) {
        if (pending.size() >= MAX_PENDING) pending.pollFirst();
        pending.addLast(receipt);
    }

    /** The receipt body; {@code frame} adds the frame and, for APPLIED/EXPIRED/REPLACED, its values. */
    String receipt(String chainId, long revision, String stage, CentreFrame frame, String detail) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chainId", chainId);
        out.put("revision", revision);
        out.put("stage", stage);
        out.put("source", serviceId);
        if (frame != null) {
            out.put("frameSeq", frame.seq());
            out.put("frameTime", frame.publishedAt());
            List<Map<String, Object>> values = values(frame);
            if (!values.isEmpty()) {
                out.put("valuesKind", "APPLIED".equals(stage) ? "FIRST" : "LAST");
                out.put("values", values);
            }
        }
        if (detail != null) out.put("detail", detail);
        try {
            return JSON.writeValueAsString(out);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("receipt not serialisable", ex);
        }
    }

    /**
     * What {@code frame} priced each adjusted strike with: the fitted centre, the offset, the
     * centre the strategies use and its band half-width. Strikes with no offset are left out.
     */
    static List<Map<String, Object>> values(CentreFrame frame) {
        SurfaceCenter.View view = frame.view();
        List<Map<String, Object>> out = new ArrayList<>();
        if (view == null) return out;
        StrikeOffsets adjust = view.adjust();
        double[] strikes = adjust.strikes();
        double[] offsets = adjust.offsets();
        double forward = view.forward();
        for (int i = 0; i < strikes.length; i++) {
            if (offsets[i] == 0) continue;
            double strike = strikes[i];
            double lnk = Math.log(strike / forward);
            double adjusted = view.centerAt(lnk, strike);
            double raw = CenterBand.centerAt(view.center(), lnk);
            double theta = CenterBand.thetaC(adjusted, view.profile(), forward, view.tau(), frame.optionTick(), lnk);
            if (!Double.isFinite(adjusted) || !Double.isFinite(raw) || !Double.isFinite(theta)) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("strike", strike);
            row.put("forward", forward);
            row.put("centreRaw", raw);
            row.put("offset", offsets[i]);
            row.put("centreAdjusted", adjusted);
            row.put("thetaC", theta);
            out.add(row);
        }
        return out;
    }
}
