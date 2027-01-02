package com.quantlink.fin.runner.panel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.runner.centre.CentreFrame;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.quantlink.fin.runtime.panel.center.CenterRecord;
import com.quantlink.fin.runtime.panel.center.CenterTrack;
import com.quantlink.fin.runtime.panel.center.SurfaceCenter;
import com.quantlink.fin.runtime.panel.fit.SviFit;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Where a chain's centre survives a restart.
 *
 * <p>The centre is a one-trading-day EMA and its band is calibrated from the
 * last two trading days: a panel that forgot them on every restart would show
 * a freshly seeded centre and a floor-only band for days. The state lives with
 * the process that computes it, one JSON file per contract month, written
 * atomically, and {@link #replicated} keeps a backup copy in the live database
 * through the control plane, which stores it as sent and computes nothing.</p>
 */
public interface CenterStore {
    Logger log = LoggerFactory.getLogger(CenterStore.class);
    /** The persisted track of {@code chainId}, or null when there is none or it cannot be read. */
    CenterTrack.State load(String chainId);

    void save(String chainId, CenterTrack.State state);

    /** Finishes what is still being written; the process is stopping. */
    default void close() {
    }

    /** Where the backup copy goes: the control plane, which keeps it in the live database. */
    interface Backup {
        /** The backed-up JSON of a chain's centre, null when there is none. */
        String load(String chainId) throws IOException, InterruptedException;

        /** Stores a chain's centre JSON; false when it did not arrive. */
        boolean save(String chainId, String json);
    }

    /** Keeps nothing: every start seeds a new centre. */
    static CenterStore none() {
        return new CenterStore() {
            @Override
            public CenterTrack.State load(String chainId) {
                return null;
            }

            @Override
            public void save(String chainId, CenterTrack.State state) {
                // nothing is kept
            }
        };
    }

    /** One file per chain under {@code directory}. */
    static CenterStore files(Path directory) {
        return new JsonFiles(directory);
    }

    /** The files under {@code directory}, each save also sent to {@code backup}. */
    static CenterStore replicated(Path directory, Backup backup) {
        return new Replicated(new JsonFiles(directory), backup);
    }

    /** JSON files; the algorithm tag keeps a state of another centre definition from being restored. */
    final class JsonFiles implements CenterStore {
        /** Bumped whenever the centre's definition changes: such a state is not restored, it is rebuilt. */
        /** The centre frames carry the same tag: a state file is only restored by the algorithm that wrote it. */
        static final String ALGORITHM = CentreFrame.SCHEME;
        private static final ObjectMapper JSON = new ObjectMapper();
        private final Path directory;

        JsonFiles(Path directory) {
            this.directory = directory;
        }

        Path file(String chainId) {
            return directory.resolve("center-" + chainId.toLowerCase(Locale.ROOT) + ".json");
        }

        @Override
        public CenterTrack.State load(String chainId) {
            return decodeOrNull(read(chainId), file(chainId).toString());
        }

        @Override
        public void save(String chainId, CenterTrack.State state) {
            write(chainId, encode(state, System.currentTimeMillis()));
        }

        /** The file's JSON, or null when there is none or it belongs to another algorithm. */
        JsonNode read(String chainId) {
            Path file = file(chainId);
            if (!Files.isRegularFile(file)) return null;
            try {
                return usable(JSON.readTree(file.toFile()), file.toString());
            } catch (IOException | RuntimeException ex) {
                log.warn("[panel] centre state {} unreadable ({}); rebuilding", file, ex.getClass().getSimpleName(), QuantLinkLog.event("fin.runner.system.center_store"));
                return null;
            }
        }

        /** The JSON when it is a state of this algorithm, else null. */
        static JsonNode usable(JsonNode root, String source) {
            if (root == null || !root.isObject()) return null;
            if (!ALGORITHM.equals(root.path("algorithm").asText())) {
                log.info("[panel] centre state {} is from another algorithm; rebuilding", source, QuantLinkLog.event("fin.runner.system.center_store"));
                return null;
            }
            return root;
        }

        static CenterTrack.State decodeOrNull(JsonNode root, String source) {
            if (root == null) return null;
            try {
                return decode(root);
            } catch (RuntimeException ex) {
                log.warn("[panel] centre state {} unreadable ({}); rebuilding", source, ex.getClass().getSimpleName(), QuantLinkLog.event("fin.runner.system.center_store"));
                return null;
            }
        }

        void write(String chainId, JsonNode root) {
            Path file = file(chainId);
            try {
                Files.createDirectories(directory);
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                JSON.writeValue(temp.toFile(), root);
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ex) {
                log.warn("[panel] centre state {} not saved: {}", file, ex.getMessage(), QuantLinkLog.event("fin.runner.system.center_store"));
            }
        }

        /** The state as JSON; {@code savedAt} says which of two copies is the newer. */
        static ObjectNode encode(CenterTrack.State state, long savedAtMs) {
            ObjectNode root = JSON.createObjectNode();
            root.put("algorithm", ALGORITHM);
            root.put("savedAt", savedAtMs);
            root.put("product", state.product());
            SviFit.Svi previous = state.previous();
            if (previous == null) {
                root.putNull("previous");
            } else {
                ArrayNode params = root.putArray("previous");
                params.add(previous.a()).add(previous.b()).add(previous.rho())
                    .add(previous.m()).add(previous.sig());
            }
            ArrayNode spreads = root.putArray("spreads");
            for (double value : state.spreads()) spreads.add(value);
            SurfaceCenter.State center = state.center();
            if (center == null) {
                root.putNull("center");
                return root;
            }
            ObjectNode node = root.putObject("center");
            doubles(node.putArray("grid"), center.center());
            node.put("seedDay", center.seedDay().toString());
            node.put("prevValidDay", center.prevValidDay().toString());
            node.put("prevValidSeconds", center.prevValidSeconds());
            ArrayNode records = node.putArray("records");
            for (CenterRecord record : center.records()) {
                ObjectNode item = records.addObject();
                item.put("day", record.tradingDay().toString());
                item.put("atMs", record.atMs());
                item.put("tau", record.tau());
                doubles(item.putArray("x"), record.x());
                doubles(item.putArray("d"), record.d());
                doubles(item.putArray("loo"), record.loo());
                doubles(item.putArray("m"), record.m());
            }
            return root;
        }

        static CenterTrack.State decode(JsonNode root) {
            JsonNode params = root.path("previous");
            SviFit.Svi previous = params.isArray() && params.size() == 5
                ? new SviFit.Svi(params.get(0).asDouble(), params.get(1).asDouble(),
                    params.get(2).asDouble(), params.get(3).asDouble(), params.get(4).asDouble())
                : null;
            List<Double> spreads = new ArrayList<>();
            for (JsonNode value : root.path("spreads")) spreads.add(value.asDouble());
            JsonNode node = root.path("center");
            SurfaceCenter.State center = null;
            if (node.isObject()) {
                List<CenterRecord> records = new ArrayList<>();
                for (JsonNode item : node.path("records")) {
                    records.add(new CenterRecord(LocalDate.parse(item.path("day").asText()),
                        item.path("atMs").asLong(), item.path("tau").asDouble(),
                        doubles(item.path("x")), doubles(item.path("d")),
                        doubles(item.path("loo")), doubles(item.path("m"))));
                }
                center = new SurfaceCenter.State(doubles(node.path("grid")),
                    LocalDate.parse(node.path("seedDay").asText()),
                    LocalDate.parse(node.path("prevValidDay").asText()),
                    node.path("prevValidSeconds").asDouble(), records);
            }
            return new CenterTrack.State(root.path("product").asText(), previous, spreads, center);
        }

        private static void doubles(ArrayNode into, double[] values) {
            for (double value : values) into.add(value);
        }

        private static double[] doubles(JsonNode node) {
            double[] out = new double[node.size()];
            for (int i = 0; i < out.length; i++) out[i] = node.get(i).asDouble();
            return out;
        }
    }

    /**
     * The local files plus a backup copy in the live database. A save writes
     * the file at once and sends the copy from its own thread, so a slow or
     * absent control plane never holds up the centre. A load takes the copy
     * whose centre has run further on the trading clock ({@link Progress}),
     * the file on a tie, and writes the backup to the file when that is the
     * one: a new host, or one whose disk was lost, starts from the database.
     *
     * <p>The wall-clock {@code savedAt} only labels a copy. It does not decide
     * which one is newer: a host whose clock was stepped would otherwise keep
     * restoring a stale copy stamped in its own future.</p>
     */
    final class Replicated implements CenterStore {
        /**
         * How far a copy's centre has run: the trading day and session second
         * of its last update, then the number of frames its spread history
         * holds. A copy with no centre yet comes before any copy with one.
         */
        record Progress(LocalDate day, double seconds, int frames) {
            static Progress of(JsonNode root) {
                JsonNode center = root.path("center");
                int frames = root.path("spreads").size();
                if (!center.isObject()) return new Progress(LocalDate.MIN, Double.NEGATIVE_INFINITY, frames);
                LocalDate day;
                try {
                    day = LocalDate.parse(center.path("prevValidDay").asText());
                } catch (RuntimeException ex) {
                    day = LocalDate.MIN;
                }
                return new Progress(day, center.path("prevValidSeconds").asDouble(Double.NEGATIVE_INFINITY),
                    frames);
            }

            boolean isAfter(Progress other) {
                int byDay = day.compareTo(other.day);
                if (byDay != 0) return byDay > 0;
                int bySeconds = Double.compare(seconds, other.seconds);
                if (bySeconds != 0) return bySeconds > 0;
                return frames > other.frames;
            }
        }

        private static final ObjectMapper JSON = new ObjectMapper();
        /** Saves come every five minutes per chain; a queue this long only fills when the control plane is down. */
        private static final int QUEUE = 64;
        private final JsonFiles files;
        private final Backup backup;
        private final ThreadPoolExecutor sender;

        Replicated(JsonFiles files, Backup backup) {
            this.files = files;
            this.backup = backup;
            this.sender = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE), task -> {
                    Thread thread = new Thread(task, "qf-panel-center-backup");
                    thread.setDaemon(true);
                    return thread;
                },
                // the newest copy is the one worth keeping
                new ThreadPoolExecutor.DiscardOldestPolicy());
        }

        @Override
        public CenterTrack.State load(String chainId) {
            JsonNode local = files.read(chainId);
            JsonNode remote = null;
            try {
                String json = backup.load(chainId);
                if (json != null) remote = JsonFiles.usable(JSON.readTree(json), "backup of " + chainId);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException ex) {
                log.info("[panel] centre backup of {} not read: {}", chainId, ex.getMessage(), QuantLinkLog.event("fin.runner.system.center_store"));
            }
            if (remote != null && (local == null || Progress.of(remote).isAfter(Progress.of(local)))) {
                CenterTrack.State restored = JsonFiles.decodeOrNull(remote, "backup of " + chainId);
                if (restored != null) {
                    log.info("[panel] centre of {} restored from the database backup", chainId, QuantLinkLog.event("fin.runner.system.center_store"));
                    files.write(chainId, remote);
                    return restored;
                }
            }
            return JsonFiles.decodeOrNull(local, files.file(chainId).toString());
        }

        @Override
        public void save(String chainId, CenterTrack.State state) {
            ObjectNode root = JsonFiles.encode(state, System.currentTimeMillis());
            files.write(chainId, root);
            String json = root.toString();
            sender.execute(() -> {
                if (!backup.save(chainId, json)) {
                    log.warn("[panel] centre backup of {} not stored; the file is current", chainId, QuantLinkLog.event("fin.runner.system.center_store"));
                }
            });
        }

        @Override
        public void close() {
            sender.shutdown();
            try {
                if (!sender.awaitTermination(5, TimeUnit.SECONDS)) sender.shutdownNow();
            } catch (InterruptedException ex) {
                sender.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
