package com.quantlink.fin.runner.panel;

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

/**
 * Where a chain's centre survives a restart.
 *
 * <p>The centre is a one-trading-day EMA and its band is calibrated from the
 * last two trading days: a panel that forgot them on every restart would show
 * a freshly seeded centre and a floor-only band for days. The state lives with
 * the process that computes it, one JSON file per contract month, written
 * atomically. The control plane only ever sees the published snapshots.</p>
 */
public interface CenterStore {
    /** The persisted track of {@code chainId}, or null when there is none or it cannot be read. */
    CenterTrack.State load(String chainId);

    void save(String chainId, CenterTrack.State state);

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

    /** JSON files; the algorithm tag keeps a state of another centre definition from being restored. */
    final class JsonFiles implements CenterStore {
        /** Bumped whenever the centre's definition changes: such a state is not restored, it is rebuilt. */
        static final String ALGORITHM = "scheme-d-center-m17";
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
            Path file = file(chainId);
            if (!Files.isRegularFile(file)) return null;
            try {
                JsonNode root = JSON.readTree(file.toFile());
                if (!ALGORITHM.equals(root.path("algorithm").asText())) {
                    System.out.println("[panel] centre state " + file + " is from another algorithm; rebuilding");
                    return null;
                }
                return decode(root);
            } catch (IOException | RuntimeException ex) {
                System.out.println("[panel] centre state " + file + " unreadable ("
                    + ex.getClass().getSimpleName() + "); rebuilding");
                return null;
            }
        }

        @Override
        public void save(String chainId, CenterTrack.State state) {
            Path file = file(chainId);
            try {
                Files.createDirectories(directory);
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                JSON.writeValue(temp.toFile(), encode(state));
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ex) {
                System.out.println("[panel] centre state " + file + " not saved: " + ex.getMessage());
            }
        }

        static ObjectNode encode(CenterTrack.State state) {
            ObjectNode root = JSON.createObjectNode();
            root.put("algorithm", ALGORITHM);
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
}
