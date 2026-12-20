package com.quantlink.fin.runner.centre;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The centre service's side of the manual adjustments (docs/architecture/33 §5.2): reads the
 * confirmed versions from the control plane every few seconds, keeps a local copy of each, hands
 * a newer one to the centre, and reports which revision its frames carry and which expired.
 *
 * <p>Runs on its own thread, never on the centre's: the control plane may be slow or down, and
 * then the local copies stay in force.</p>
 */
public final class CentreAdjustments {
    /** Where the adjustments are applied: the centre engine. */
    public interface Target {
        List<String> chainIds();

        long adjustRevision(String chainId);

        /** @return true when adopted (newer than the one held) */
        boolean setAdjustment(CentreAdjustment adjustment);

        /** Adjustments that went out of force since the last call, chain → revision, each once. */
        Map<String, Long> newlyExpiredAdjustments();
    }

    /** The control plane's adjustment endpoints. */
    public interface Source {
        /** The latest version of each listed chain that has one, as a JSON array. */
        String fetch(List<String> chainIds) throws IOException, InterruptedException;

        boolean ack(String chainId, long revision, String state);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final CentreAdjustmentFiles files;
    private final Source source;
    /** The revision each chain's published frames carry, as the centre thread last built them. */
    private final Map<String, Long> published = new ConcurrentHashMap<>();
    /** The revision of each chain whose APPLIED receipt was delivered. */
    private final Map<String, Long> acked = new ConcurrentHashMap<>();
    private final Map<String, Long> expiredPending = new ConcurrentHashMap<>();
    private Target restored;
    private boolean fetchWarned;

    public CentreAdjustments(CentreAdjustmentFiles files, Source source) {
        this.files = files;
        this.source = source;
    }

    /** Loads the local copies into {@code target}; at start and after a chain roll. */
    public synchronized void restore(Target target) {
        restored = target;
        for (String chainId : target.chainIds()) {
            try {
                CentreAdjustment saved = files.load(chainId);
                if (saved != null && target.setAdjustment(saved)) {
                    System.out.println("[centre] adjustment of " + chainId + " revision " + saved.revision()
                        + " restored from " + files.file(chainId));
                }
            } catch (IOException | RuntimeException ex) {
                System.out.println("[centre] adjustment file of " + chainId + " unreadable: " + ex.getMessage()
                    + "; waiting for the control plane's copy");
            }
        }
    }

    /** The centre thread built a frame of {@code chainId} carrying {@code revision}. */
    public void published(String chainId, long revision) {
        published.put(chainId, revision);
    }

    /**
     * One round: newer versions from the control plane, saved locally and adopted; receipts sent.
     *
     * @return true when a newer version was adopted and the frames should go out now
     */
    public synchronized boolean sync(Target target) {
        if (target != restored) restore(target);
        boolean adopted = false;
        List<String> chains = target.chainIds();
        if (!chains.isEmpty()) {
            try {
                JsonNode rows = JSON.readTree(source.fetch(chains));
                for (JsonNode row : rows) {
                    CentreAdjustment adjustment = CentreAdjustment.parse(row);
                    if (adjustment.revision() <= target.adjustRevision(adjustment.chainId())) continue;
                    files.save(adjustment);
                    if (target.setAdjustment(adjustment)) {
                        adopted = true;
                        System.out.println("[centre] adjustment of " + adjustment.chainId() + " revision "
                            + adjustment.revision() + " in force (" + adjustment.offsets().size() + " strikes, "
                            + adjustment.kind() + (adjustment.expiryDay() == null ? "" : " " + adjustment.expiryDay())
                            + ")");
                    }
                }
                if (fetchWarned) System.out.println("[centre] control plane reachable again for adjustments");
                fetchWarned = false;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException ex) {
                if (!fetchWarned) {
                    System.out.println("[centre] adjustments not read (" + ex.getMessage()
                        + "); the local copies stay in force");
                    fetchWarned = true;
                }
            }
        }
        receipts(target);
        return adopted;
    }

    private void receipts(Target target) {
        published.forEach((chainId, revision) -> {
            if (revision > 0 && !revision.equals(acked.get(chainId))
                && source.ack(chainId, revision, "APPLIED")) {
                acked.put(chainId, revision);
            }
        });
        expiredPending.putAll(target.newlyExpiredAdjustments());
        expiredPending.entrySet().removeIf(entry -> source.ack(entry.getKey(), entry.getValue(), "EXPIRED"));
    }
}
