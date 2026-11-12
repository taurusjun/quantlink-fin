package com.quantlink.fin.indicator.slice;

import io.aeron.Aeron;
import io.aeron.archive.client.AeronArchive;

/**
 * A2 spike: real Archive 1001 -> SBE MarketData -> EmaState.
 *
 * Run on the host that owns the Archive. It uses the latest stopped 1001
 * recording and replays it to a dedicated stream, never back to 1001.
 */
public final class ArchiveToEngineSpike {
    public static void main(String[] args) throws Exception {
        String aeronDir = "";
        String control = "aeron:udp?endpoint=127.0.0.1:8010";
        int controlStream = 8010;
        String response = "aeron:udp?endpoint=127.0.0.1:8020";
        int responseStream = 8020;
        String events = "aeron:udp?endpoint=127.0.0.1:8011";
        int eventsStream = 8011;
        int sourceStream = 1001;
        int replayStream = 9001;
        String counterparty = "SIMNOW";
        String exchange = "SHFE";
        String instrument = "au2612";
        int period = 13;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--aeron-dir" -> aeronDir = args[++i];
                case "--control-channel" -> control = args[++i];
                case "--control-stream" -> controlStream = Integer.parseInt(args[++i]);
                case "--response-channel" -> response = args[++i];
                case "--response-stream" -> responseStream = Integer.parseInt(args[++i]);
                case "--events-channel" -> events = args[++i];
                case "--events-stream" -> eventsStream = Integer.parseInt(args[++i]);
                case "--source-stream" -> sourceStream = Integer.parseInt(args[++i]);
                case "--replay-stream" -> replayStream = Integer.parseInt(args[++i]);
                case "--counterparty" -> counterparty = args[++i];
                case "--exchange" -> exchange = args[++i];
                case "--instrument" -> instrument = args[++i];
                case "--period" -> period = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg: " + args[i]);
            }
        }
        if (sourceStream == replayStream) {
            throw new IllegalArgumentException("replay stream must differ from source stream");
        }

        Aeron.Context context = new Aeron.Context();
        if (!aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        Aeron aeron = Aeron.connect(context);
        AeronArchive archive = AeronArchive.connect(new AeronArchive.Context()
            .aeron(aeron)
            .controlRequestChannel(control)
            .controlRequestStreamId(controlStream)
            .controlResponseChannel(response)
            .controlResponseStreamId(responseStream)
            .recordingEventsChannel(events)
            .recordingEventsStreamId(eventsStream));

        AeronArchiveAdapter adapter = new AeronArchiveAdapter(
            aeron, archive, "aeron:ipc", replayStream, sourceStream,
            new SbeMarketEventDecoder(counterparty, exchange));
        try {
            StreamCut cut = adapter.lastCut();
            if (cut.recordingId() <= 0 || cut.nextPosition() <= adapter.firstPosition(cut.recordingId())) {
                throw new IllegalStateException("no stopped 1001 recording with data");
            }
            IndicatorSpec spec = new IndicatorSpec(
                "archive-ema-" + instrument, counterparty, exchange, instrument, "1m", period);
            FakeLeaseAuthority leases = new FakeLeaseAuthority(1, 3_600_000);
            Lease lease = leases.acquire("archive-spike");
            ValueStore values = new ValueStore(leases);
            IndicatorEngine engine = new IndicatorEngine(adapter, leases, values);
            engine.start(lease);
            engine.loadCatalog(java.util.List.of(spec));
            engine.seedLiveCut(cut);
            engine.addIndicator(spec);
            IndicatorState state = engine.state(spec.indicatorId());
            long first = adapter.firstPosition(cut.recordingId());
            if (adapter.frames() == 0) {
                throw new IllegalStateException("replay produced no frames");
            }
            if (adapter.lastFrameEnd() != cut.nextPosition()) {
                throw new IllegalStateException("last frame end " + adapter.lastFrameEnd()
                    + " != replay stop " + cut.nextPosition());
            }
            if (adapter.lastFrameStart() + adapter.lastFrameLength()
                != adapter.lastFrameEnd()) {
                throw new IllegalStateException("frameStart + frameLength != frameEnd");
            }
            if (adapter.lastFrameLength() <= adapter.lastPayloadLength()) {
                throw new IllegalStateException("frameLength " + adapter.lastFrameLength()
                    + " <= payloadLength " + adapter.lastPayloadLength());
            }
            System.out.printf(
                "{\"recordingId\":%d,\"sessionId\":%d,\"from\":%d,\"to\":%d,"
                    + "\"instrument\":\"%s\",\"fragments\":%d,"
                    + "\"lastFrameStart\":%d,\"lastFrameEnd\":%d,"
                    + "\"lastFrameLength\":%d,\"lastPayloadLength\":%d,"
                    + "\"lastEventTimeMillis\":%d,\"samples\":%d,\"ema\":%.10f}%n",
                cut.recordingId(), cut.sessionId(), first, cut.nextPosition(),
                instrument, adapter.frames(), adapter.lastFrameStart(),
                adapter.lastFrameEnd(), adapter.lastFrameLength(),
                adapter.lastPayloadLength(), adapter.lastEventTimeMillis(),
                state.samples(), state.value());
        } finally {
            adapter.close();
        }
    }
}
