package com.quantlink.fin.indicator.slice;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal single-writer indicator engine for the vertical slice.
 *
 * <p>It intentionally models only 1m EMA, but keeps the production seams:
 * catalog, Archive replay, state snapshot, applyCut, lease/fencing and KV.</p>
 */
public final class IndicatorEngine {
    private final Archive archive;
    private final LeaseAuthority leases;
    private final ValueStore values;
    private final EmaOperator operator = new EmaOperator();

    private final Map<String, IndicatorSpec> specs = new LinkedHashMap<>();
    private final Map<String, IndicatorState> states = new LinkedHashMap<>();

    private Lease lease;
    private StreamCut liveCut = new StreamCut(1, 1001, 0, 0, 0, 0);

    public IndicatorEngine(Archive archive, LeaseAuthority leases, ValueStore values) {
        this.archive = archive;
        this.leases = leases;
        this.values = values;
    }

    public synchronized void start(Lease lease) {
        if (!leases.isCurrent(lease)) throw new IllegalStateException("lease is not current");
        this.lease = lease;
    }

    public synchronized void seedLiveCut(StreamCut cut) {
        this.liveCut = cut;
    }

    public synchronized void loadCatalog(Collection<IndicatorSpec> catalog) {
        for (IndicatorSpec spec : catalog) {
            specs.put(spec.indicatorId(), spec);
            states.putIfAbsent(spec.indicatorId(), createState(spec));
        }
    }

    /**
     * Hot add. The producer captures applyCut at this safe point, then replays
     * Archive history only up to that cut. Events after the cut go through
     * onEvent(), not replay.
     */
    public synchronized ApplyCut addIndicator(IndicatorSpec spec) {
        return addIndicator(spec, null, null);
    }

    /**
     * Barrier-correct hot add:
     * 1. subscribe/buffer live BEFORE capturing applyCut
     * 2. persist applyCut
     * 3. replay archive only to the cut
     * 4. switch to live and drain buffered events after the cut
     */
    public synchronized ApplyCut addIndicator(IndicatorSpec spec, LiveFeed live,
                                               FileApplyCutJournal journal) {
        if (live != null) live.beginBuffer();
        StreamCut cut = liveCut;
        ApplyCut applyCut = new ApplyCut(
            java.util.UUID.randomUUID().toString(), spec.indicatorId(), cut,
            System.currentTimeMillis());
        if (journal != null) {
            try {
                journal.write(applyCut);
            } catch (java.io.IOException ex) {
                throw new IllegalStateException("failed to persist applyCut", ex);
            }
        }

        IndicatorState state = createState(spec);
        archive.replay(cut.recordingId(), archive.firstPosition(cut.recordingId()),
            cut.nextPosition(), event -> {
                if (event.inputKey().equals(spec.inputKey())) state.onEvent(event);
            });
        specs.put(spec.indicatorId(), spec);
        states.put(spec.indicatorId(), state);
        publish(spec, state);

        if (live != null) {
            live.subscribe(this::onEvent);
            live.endBuffer();
            for (MarketEvent event : live.drainAfter(cut.nextPosition())) {
                if (event.inputKey().equals(spec.inputKey())) onEvent(event);
            }
        }
        return applyCut;
    }

    /**
     * Resume a hot add after producer/replay crash. The applyCut and journal
     * entry are already durable; recreate state from the archive and only
     * then publish/route the indicator.
     */
    public synchronized ApplyCut resumeAdd(IndicatorSpec spec, ApplyCut applyCut, LiveFeed live) {
        if (!spec.indicatorId().equals(applyCut.indicatorId())) {
            throw new IllegalArgumentException("applyCut belongs to another indicator");
        }
        if (live != null) live.beginBuffer();
        liveCut = applyCut.cut();
        IndicatorState state = createState(spec);
        archive.replay(applyCut.cut().recordingId(),
            archive.firstPosition(applyCut.cut().recordingId()),
            applyCut.cut().nextPosition(), event -> {
                if (event.inputKey().equals(spec.inputKey())) state.onEvent(event);
            });
        specs.put(spec.indicatorId(), spec);
        states.put(spec.indicatorId(), state);
        publish(spec, state);
        if (live != null) {
            live.subscribe(this::onEvent);
            live.endBuffer();
            for (MarketEvent event : live.drainAfter(applyCut.cut().nextPosition())) {
                if (event.inputKey().equals(spec.inputKey())) onEvent(event);
            }
        }
        return applyCut;
    }

    /** Live path: one scoped event at a time. */
    public synchronized void onEvent(MarketEvent event) {
        liveCut = new StreamCut(liveCut.recordingId(), liveCut.streamId(),
            event.sessionId(), event.position(), event.nextPosition(), event.eventTimeMillis());
        for (Map.Entry<String, IndicatorSpec> entry : specs.entrySet()) {
            IndicatorSpec spec = entry.getValue();
            if (!spec.inputKey().equals(event.inputKey())) continue;
            IndicatorState state = states.get(entry.getKey());
            state.onEvent(event);
            publish(spec, state);
        }
    }

    public synchronized EngineSnapshot.Snapshot snapshot() {
        Map<String, EngineSnapshot.IndicatorSnapshot> out = new LinkedHashMap<>();
        for (Map.Entry<String, IndicatorState> entry : states.entrySet()) {
            out.put(entry.getKey(), new EngineSnapshot.IndicatorSnapshot(
                entry.getKey(), liveCut.eventTimeMillis(), entry.getValue().stateType(), entry.getValue().snapshotJson()));
        }
        return new EngineSnapshot.Snapshot(out, liveCut, System.currentTimeMillis());
    }

    /**
     * Restart path: restore state at snapshot.cut, then replay the exact
     * exclusive gap (snapshot.nextPosition, archiveHead.nextPosition).
     */
    public synchronized void restart(EngineSnapshot.Snapshot snapshot, Lease lease) {
        start(lease);
        liveCut = snapshot.cut();
        for (Map.Entry<String, EngineSnapshot.IndicatorSnapshot> entry : snapshot.indicators().entrySet()) {
            IndicatorSpec spec = specs.get(entry.getKey());
            if (spec == null) throw new IllegalStateException("missing catalog spec: " + entry.getKey());
            states.put(entry.getKey(), restoreState(entry.getValue()));
        }
        StreamCut target = archive.lastCut();
        if (target.recordingId() == liveCut.recordingId()) {
            archive.replay(liveCut.recordingId(), liveCut.nextPosition(), target.nextPosition(), event -> {
                for (Map.Entry<String, IndicatorSpec> entry : specs.entrySet()) {
                    IndicatorSpec spec = entry.getValue();
                    if (!spec.inputKey().equals(event.inputKey())) continue;
                    IndicatorState state = states.get(entry.getKey());
                    state.onEvent(event);
                    publish(spec, state);
                }
            });
        }
        liveCut = target;
    }

    public synchronized IndicatorState state(String indicatorId) {
        return states.get(indicatorId);
    }

    public synchronized StreamCut liveCut() {
        return liveCut;
    }

    public ValueStore values() {
        return values;
    }

    private IndicatorState createState(IndicatorSpec spec) {
        if ("1d".equals(spec.timeframe())) {
            return new DailyBarState(new TradingCalendar(java.util.Set.of()));
        }
        return new EmaState(spec.period());
    }

    private static IndicatorState restoreState(EngineSnapshot.IndicatorSnapshot snapshot) {
        return switch (snapshot.stateType()) {
            case "DAILY_BAR" -> DailyBarState.restoreJson(snapshot.stateJson());
            case "EMA" -> EmaState.restoreJson(snapshot.stateJson());
            default -> throw new IllegalStateException("unknown state type: " + snapshot.stateType());
        };
    }

    private void publish(IndicatorSpec spec, IndicatorState state) {
        if (state.initialized()) {
            values.publish(lease, spec.indicatorId(), state.value(),
                liveCut.eventTimeMillis(), state.lastSeq());
        }
    }
}
