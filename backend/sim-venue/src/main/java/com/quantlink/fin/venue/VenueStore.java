package com.quantlink.fin.venue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Atomic snapshot + append-only state journal for a standalone Sim Venue.
 *
 * <p>The snapshot is the recovery source. The journal keeps every state
 * transition for audit and for recovering the latest state if the snapshot
 * was not written before a crash. Both files are local to the venue host and
 * intentionally do not depend on PostgreSQL.
 */
public final class VenueStore {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(SerializationFeature.INDENT_OUTPUT);
    /** One journal entry per line: compact, so no platform line separator gets inside it. */
    private static final ObjectMapper LINE = new ObjectMapper();

    private final Path snapshotFile;
    private final Path journalFile;
    private volatile VenueSnapshot latest;
    private volatile long sequenceGap;

    public VenueStore(Path snapshotFile, Path journalFile) {
        this.snapshotFile = snapshotFile;
        this.journalFile = journalFile;
    }

    public synchronized VenueSnapshot load() throws IOException {
        sequenceGap = 0;
        VenueSnapshot snapshot = null;
        if (snapshotFile != null && Files.isRegularFile(snapshotFile)) {
            snapshot = JSON.readValue(snapshotFile.toFile(), VenueSnapshot.class);
        }
        VenueSnapshot journalState = lastJournalState();
        if (snapshot == null
            || (journalState != null && journalState.sequence() > snapshot.sequence())) {
            latest = journalState != null ? journalState : snapshot;
        } else {
            latest = snapshot;
        }
        return latest;
    }

    private VenueSnapshot lastJournalState() throws IOException {
        if (journalFile == null || !Files.isRegularFile(journalFile)) return null;
        List<String> lines = Files.readAllLines(journalFile, StandardCharsets.UTF_8);
        VenueSnapshot last = null;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            VenueSnapshot parsed;
            try {
                parsed = JSON.readValue(line, VenueSnapshot.class);
            } catch (IOException ignored) {
                // torn line; keep the previous valid state
                continue;
            }
            if (last != null && parsed.sequence() > last.sequence() + 1) {
                sequenceGap += parsed.sequence() - last.sequence() - 1;
            }
            if (last == null || parsed.sequence() >= last.sequence()) {
                last = parsed;
            }
        }
        return last;
    }

    public synchronized void save(VenueSnapshot snapshot) throws IOException {
        latest = snapshot;
        if (snapshotFile != null) {
            Files.createDirectories(snapshotFile.toAbsolutePath().getParent());
            Path tmp = snapshotFile.resolveSibling(snapshotFile.getFileName() + ".tmp");
            Files.writeString(tmp, JSON.writeValueAsString(snapshot), StandardCharsets.UTF_8);
            Files.move(tmp, snapshotFile, StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
        }
        if (journalFile != null) {
            Files.createDirectories(journalFile.toAbsolutePath().getParent());
            String line = LINE.writeValueAsString(snapshot) + "\n";
            Files.writeString(journalFile, line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    public synchronized VenueSnapshot latest() {
        return latest;
    }

    public long sequenceGap() {
        return sequenceGap;
    }

    public long journalBytes() {
        try {
            return journalFile != null && Files.isRegularFile(journalFile)
                ? Files.size(journalFile) : 0;
        } catch (IOException ex) {
            return 0;
        }
    }

    public static VenueSnapshot capture(String accountId, long sequence, SimExchange exchange) {
        List<VenueSnapshot.Position> positions = new ArrayList<>();
        for (SimExchange.SimPosition position : exchange.positionsSnapshot()) {
            positions.add(new VenueSnapshot.Position(position.instrumentId(),
                position.netQty(), position.avgPrice(),
                exchange.realisedPnl(position.instrumentId()),
                position.todayLong(), position.todayShort(),
                position.yesterdayLong(), position.yesterdayShort()));
        }
        List<VenueSnapshot.Order> orders = new ArrayList<>();
        for (SimExchange.OpenOrder order : exchange.openOrders()) {
            SimOrderRequest request = order.request();
            orders.add(new VenueSnapshot.Order(
                request.clientOrderId(), request.instrumentId(),
                request.side() == SimSide.BUY ? "B" : "S", request.price(),
                request.qty(), order.remaining(), order.filled(), order.filledAmount(),
                request.market(), request.timeInForce().name(), request.requestId(),
                request.strategyKey(), request.accountId(), request.offset()));
        }
        return new VenueSnapshot(VenueSnapshot.CURRENT_VERSION, sequence, accountId,
            exchange.account().cash(), exchange.account().fees(), positions, orders);
    }

    public static void restore(SimExchange exchange, VenueSnapshot snapshot) {
        if (snapshot == null) return;
        exchange.seedAccount(snapshot.cash(), snapshot.fees());
        for (VenueSnapshot.Position position : snapshot.positions()) {
            int todayLong = position.todayLong();
            int todayShort = position.todayShort();
            int yesterdayLong = position.yesterdayLong();
            int yesterdayShort = position.yesterdayShort();
            // Version 1 snapshots only stored netQty. Treat those positions as
            // today's position so CLOSE_TODAY keeps working after an upgrade.
            if (todayLong + todayShort + yesterdayLong + yesterdayShort == 0
                && position.netQty() != 0) {
                todayLong = Math.max(0, position.netQty());
                todayShort = Math.max(0, -position.netQty());
            }
            exchange.seedPosition(position.instrumentId(), position.netQty(),
                position.avgPrice(), position.realisedPnl(),
                todayLong, todayShort, yesterdayLong, yesterdayShort);
        }
        for (VenueSnapshot.Order order : snapshot.orders()) {
            SimOrderRequest request = new SimOrderRequest(
                order.clientOrderId(), order.instrumentId(),
                "B".equals(order.side()) ? SimSide.BUY : SimSide.SELL,
                order.price(), order.qty(), order.market(),
                SimTimeInForce.valueOf(order.timeInForce()), order.requestId(),
                order.strategyKey(), order.accountId(), order.offset());
            exchange.seedOrder(request, order.remaining(), order.filled(), order.filledAmount());
        }
    }
}
