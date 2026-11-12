package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.mapper.IndicatorMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.sbe.IndicatorValueDecoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * P1-03 (option A): the Agent computes strategy indicators and publishes them;
 * the management plane only stores the value and forwards it to the UI.
 */
@Component
public class IndicatorStreamConsumer {
    private static final Logger log = LoggerFactory.getLogger(IndicatorStreamConsumer.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ThrottledLog pollError = new ThrottledLog(5000);

    private final IndicatorMapper indicators;
    private final MarketDataBroadcaster broadcaster;
    private final boolean enabled;
    private final String aeronDir;
    private Aeron aeron;
    private Subscription subscription;
    private volatile boolean running;
    private Thread worker;

    public IndicatorStreamConsumer(IndicatorMapper indicators,
                                   MarketDataBroadcaster broadcaster,
                                   @Value("${qf.aeron.enabled:false}") boolean enabled,
                                   @Value("${qf.aeron.dir:}") String aeronDir) {
        this.indicators = indicators;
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
            subscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.INDICATOR);
            running = true;
            worker = new Thread(this::run, "qf-indicator-stream");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                Subscription current = subscription;
                if (current == null || current.isClosed()) return;
                current.poll(this::onValue, 20);
            } catch (io.aeron.exceptions.AeronException ex) {
                // The media driver is gone. Stop polling instead of touching an
                // image whose native buffers are being torn down.
                log.warn("[indicator] Aeron stream stopped: {}", ex.getMessage());
                return;
            } catch (RuntimeException ex) {
                if (pollError.allow()) {
                    log.warn("[indicator] poll failed (throttled)", ex);
                }
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void onValue(org.agrona.DirectBuffer buffer, int offset, int length,
                         io.aeron.logbuffer.Header header) {
        try {
            IndicatorValueDecoder decoder = new IndicatorValueDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String id = decoder.indicatorId();
            double value = decoder.value();
            boolean stale = decoder.stale() != 0;
            indicators.insertValue(id, value, stale ? "STALE" : "OK", "");
            long epochNanos = decoder.timestamp();
            if (epochNanos < 1_000_000_000_000L) {
                // Old producer or a monotonic clock leaked through: never render 1970.
                epochNanos = System.currentTimeMillis() * 1_000_000L;
            }
            long timestampMs = epochNanos / 1_000_000L;
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", "indicator");
            event.put("id", id);
            event.put("value", value);
            event.put("status", stale ? "STALE" : "OK");
            event.put("timestampMs", timestampMs);
            event.put("source", "AGENT");
            broadcaster.broadcast(JSON.writeValueAsString(event));
        } catch (Exception ignored) {
            // A malformed value or serialization failure must not stop the stream.
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (!AeronWorker.stop(worker, 5000)) {
            log.warn("[indicator] worker did not stop in 5s; keeping resources open");
            return;
        }
        if (subscription != null) subscription.close();
        if (aeron != null) aeron.close();
    }
}
