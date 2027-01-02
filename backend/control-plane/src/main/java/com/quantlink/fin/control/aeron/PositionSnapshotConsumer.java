package com.quantlink.fin.control.aeron;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.market.WsJson;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.PositionSnapshotService;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.PositionSnapshotV2Decoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.agrona.DirectBuffer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Receives venue position snapshots and replaces the local position book for
 * the snapshot account. A zero-length instrumentId is the end-of-snapshot marker.
 */
@Component
public class PositionSnapshotConsumer {
    private static final Logger log = LoggerFactory.getLogger(PositionSnapshotConsumer.class);

    private final PositionSnapshotService positionSnapshots;
    private final MarketDataBroadcaster broadcaster;
    private final boolean enabled;
    private final String aeronDir;
    private final Map<String, List<PositionSnapshotService.Row>> buffers = new HashMap<>();
    private final Map<String, Long> lastSnapshotTs = new HashMap<>();
    private Aeron aeron;
    private Subscription ctpSubscription;
    private Subscription guoshengSubscription;
    private Subscription simVenueSubscription;
    private Subscription simnow7x24Subscription;
    private Thread worker;
    private final ThrottledLog fragmentError = new ThrottledLog(5000);
    private volatile boolean running;

    public PositionSnapshotConsumer(PositionSnapshotService positionSnapshots,
                                    MarketDataBroadcaster broadcaster,
                                    @Value("${qf.aeron.enabled:false}") boolean enabled,
                                    @Value("${qf.aeron.dir:}") String aeronDir) {
        this.positionSnapshots = positionSnapshots;
        this.broadcaster = broadcaster;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
            aeron = Aeron.connect(context);
            ctpSubscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.POSITION_SNAPSHOT);
            guoshengSubscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.GUOSHENG_POSITION_SNAPSHOT);
            simVenueSubscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.SIMVENUE_POSITION_SNAPSHOT);
            simnow7x24Subscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.SIMNOW7X24_POSITION_SNAPSHOT);
            running = true;
            worker = new Thread(this::run, "qf-position-snapshots");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running) {
            ctpSubscription.poll((buffer, offset, length, header) ->
                handle(buffer, offset, length), 10);
            guoshengSubscription.poll((buffer, offset, length, header) ->
                handle(buffer, offset, length), 10);
            simVenueSubscription.poll((buffer, offset, length, header) ->
                handle(buffer, offset, length), 10);
            simnow7x24Subscription.poll((buffer, offset, length, header) ->
                handle(buffer, offset, length), 10);
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void handle(DirectBuffer buffer, int offset, int length) {
        try {
            PositionSnapshotV2Decoder decoder = new PositionSnapshotV2Decoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            long snapshotNanos = decoder.timestamp();
            if (snapshotNanos > 0
                && snapshotNanos < System.currentTimeMillis() * 1_000_000L - 120_000_000_000L) {
                // Do not resurrect a retired account from replayed IPC fragments.
                return;
            }
            String account = trim(decoder.accountId());
            String instrument = trim(decoder.instrumentId());
            if (instrument.isEmpty()) {
                apply(account);
            } else {
                buffers.computeIfAbsent(account, ignored -> new ArrayList<>()).add(
                    new PositionSnapshotService.Row(
                        instrument, decoder.longQty(), decoder.shortQty(),
                        decoder.todayLong(), decoder.todayShort(),
                        decoder.yesterdayLong(), decoder.yesterdayShort(),
                        decoder.avgPrice(), decoder.longAvgPrice(),
                        decoder.shortAvgPrice(), decoder.settlementPrice(),
                        decoder.timestamp()));
                broadcaster.broadcast(WsJson.event("account_position", WsJson.fields(
                    "accountId", account, "instrumentId", instrument,
                    "exchange", trim(decoder.exchange()),
                    "counterpartyId", trim(decoder.counterpartyId()),
                    "longQty", decoder.longQty(),
                    "shortQty", decoder.shortQty(),
                    "avgPrice", decoder.avgPrice(),
                    "source", "COUNTER")));
            }
        } catch (RuntimeException ex) {
            if (fragmentError.allow()) {
                log.error("[position-snapshot] fragment failed (throttled)", QuantLinkLog.event("fin.control.transport.position_snapshot_consumer"), ex);
            }
        }
    }

    private void apply(String account) {
        List<PositionSnapshotService.Row> rows = buffers.remove(account);
        if (rows == null) return;
        long newest = rows.stream().mapToLong(PositionSnapshotService.Row::timestamp).max().orElse(0);
        long previous = lastSnapshotTs.getOrDefault(account, 0L);
        if (newest > 0 && newest < previous) {
            log.warn("[position-snapshot] ignoring stale snapshot account={} ts={} last={}",
                account, newest, previous, QuantLinkLog.event("fin.control.transport.position_snapshot_consumer"));
            return;
        }
        if (newest > 0) lastSnapshotTs.put(account, newest);
        positionSnapshots.replace(account, rows, newest);
    }

    private static String trim(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) != 0) end++;
        return value.substring(0, end).trim();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (!AeronWorker.stop(worker, 5000, log, "position-snapshot")) return;
        if (ctpSubscription != null) ctpSubscription.close();
        if (guoshengSubscription != null) guoshengSubscription.close();
        if (simVenueSubscription != null) simVenueSubscription.close();
        if (simnow7x24Subscription != null) simnow7x24Subscription.close();
        if (aeron != null) aeron.close();
    }
}
