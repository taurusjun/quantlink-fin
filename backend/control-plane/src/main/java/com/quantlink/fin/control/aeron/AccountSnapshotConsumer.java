package com.quantlink.fin.control.aeron;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.market.WsJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.market.AccountSnapshotService;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.sbe.AccountSnapshotDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Consumes CTP trading-account snapshots into a reconciliation table. */
@Component
public class AccountSnapshotConsumer {
    private static final Logger log = LoggerFactory.getLogger(AccountSnapshotConsumer.class);

    private final AccountSnapshotService snapshots;
    private final MarketDataBroadcaster broadcaster;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private Subscription subscription;
    private Subscription guoshengSubscription;
    private Subscription simVenueSubscription;
    private Subscription simnow7x24Subscription;
    private Thread worker;
    private volatile boolean running;

    public AccountSnapshotConsumer(AccountSnapshotService snapshots,
                                   MarketDataBroadcaster broadcaster,
                                   @Value("${qf.aeron.enabled:false}") boolean enabled,
                                   @Value("${qf.aeron.dir:}") String aeronDir) {
        this.snapshots = snapshots;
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
            subscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.ACCOUNT_SNAPSHOT);
            guoshengSubscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.GUOSHENG_ACCOUNT_SNAPSHOT);
            simVenueSubscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.SIMVENUE_ACCOUNT_SNAPSHOT);
            simnow7x24Subscription = aeron.addSubscription(AeronStreams.CHANNEL,
                AeronStreams.SIMNOW7X24_ACCOUNT_SNAPSHOT);
            log.info("[account-snapshot] subscribed streams=2007,2015,2018,2020", QuantLinkLog.event("fin.control.transport.account_snapshot_consumer"));
            running = true;
            worker = new Thread(this::run, "qf-account-snapshots");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running) {
            subscription.poll(this::onSnapshot, 10);
            guoshengSubscription.poll(this::onSnapshot, 10);
            simVenueSubscription.poll(this::onSnapshot, 10);
            simnow7x24Subscription.poll(this::onSnapshot, 10);
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void onSnapshot(org.agrona.DirectBuffer buffer, int offset, int length,
                            io.aeron.logbuffer.Header header) {
        try {
            AccountSnapshotDecoder decoder = new AccountSnapshotDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            long snapshotNanos = decoder.timestamp();
            if (snapshotNanos > 0
                && snapshotNanos < System.currentTimeMillis() * 1_000_000L - 120_000_000_000L) {
                return;
            }
            String accountId = trim(decoder.accountId());
            snapshots.record(accountId, decoder.balance(),
                decoder.available(), decoder.margin(), decoder.commission(),
                decoder.deposit(), decoder.withdraw(), decoder.timestamp());
            long ts = decoder.timestamp();
            String asOf = java.time.Instant.ofEpochSecond(ts / 1_000_000_000L,
                ts % 1_000_000_000L).toString();
            broadcaster.broadcast(WsJson.event("account_snapshot", WsJson.fields(
                "accountId", accountId, "equity", decoder.balance(),
                "available", decoder.available(), "margin", decoder.margin(),
                "commission", decoder.commission(), "deposit", decoder.deposit(),
                "withdraw", decoder.withdraw(), "asOf", asOf, "source", "COUNTER")));
        } catch (RuntimeException ex) {
            log.warn("[account-snapshot] {}", ex.getMessage(), QuantLinkLog.event("fin.control.account.account_snapshot_consumer"));
        }
    }

    private static String trim(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) != 0) end++;
        return value.substring(0, end).trim();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (!AeronWorker.stop(worker, 5000, log, "account-snapshot")) return;
        if (subscription != null) subscription.close();
        if (guoshengSubscription != null) guoshengSubscription.close();
        if (simVenueSubscription != null) simVenueSubscription.close();
        if (simnow7x24Subscription != null) simnow7x24Subscription.close();
        if (aeron != null) aeron.close();
    }
}
