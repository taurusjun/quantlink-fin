package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sbe.CancelRequestEncoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestEncoder;
import com.quantlink.fin.sbe.OrderType;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TimeInForce;
import io.aeron.Aeron;
import io.aeron.Publication;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.agrona.concurrent.UnsafeBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional bridge from the control plane's manual-order API to the runtime.
 * Disabled by default so the API works without a media driver; enable with
 * QF_AERON_ENABLED=true when ORS/runtime is running on the same host.
 */
@Component
public class ManualOrderPublisher {
    private static final Logger log = LoggerFactory.getLogger(ManualOrderPublisher.class);

    private final boolean enabled;
    private final String aeronDir;
    private UnsafeBuffer buffer;
    private Aeron aeron;
    private Publication publication;
    private Publication cancelPublication;
    private final Map<Integer, Publication> orderPublications = new ConcurrentHashMap<>();
    private final Map<Integer, Publication> cancelPublications = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private JdbcTemplate jdbc;

    public ManualOrderPublisher(
        @Value("${qf.aeron.enabled:false}") boolean enabled,
        @Value("${qf.aeron.dir:}") String aeronDir
    ) {
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            log.info("manual order Aeron bridge disabled");
            return;
        }
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) {
                context.aeronDirectoryName(aeronDir);
            }
            aeron = Aeron.connect(context);
            publication = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
            cancelPublication = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.CANCEL_REQUEST);
            buffer = new UnsafeBuffer(new byte[1024]);
            log.info("manual order Aeron bridge enabled: channel={} stream={}",
                AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST);
        } catch (Exception ex) {
            log.warn("manual order Aeron bridge unavailable: {}", ex.getMessage());
        }
    }

    public boolean enabled() {
        return enabled && aeron != null;
    }

    public boolean connected() {
        if (!enabled() || publication == null) {
            return false;
        }
        return publication.isConnected() || orderPublications.values().stream().anyMatch(Publication::isConnected);
    }

    public Result publish(long clientOrderId, String accountId, String instrumentId,
                          String side, String offset, double price, int qty) {
        if (!enabled()) {
            return new Result(false, 0);
        }
        OrderRequestEncoder encoder = new OrderRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(instrumentId)
            .side("B".equalsIgnoreCase(side) ? Side.BUY : Side.SELL)
            .offsetFlag(offset(offset))
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(price)
            .qty(qty)
            .accountId(accountId == null ? "TEST-001" : accountId)
            .strategyId(0)
            .timestamp(System.nanoTime());
        int stream = routeStream(accountId, true);
        Publication target = targetPublication(stream, true);
        if (target == null) {
            return new Result(false, 0);
        }
        long position = target.offer(buffer, 0, encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        return new Result(position > 0, position);
    }

    private static Offset offset(String value) {
        if ("CLOSE".equalsIgnoreCase(value)) return Offset.CLOSE;
        if ("CLOSE_TODAY".equalsIgnoreCase(value)) return Offset.CLOSE_TODAY;
        if ("CLOSE_YESTERDAY".equalsIgnoreCase(value)) return Offset.CLOSE_YESTERDAY;
        return Offset.OPEN;
    }

    public Result publishCancel(long clientOrderId, String accountId, String instrumentId) {
        if (!enabled()) {
            return new Result(false, 0);
        }
        CancelRequestEncoder encoder = new CancelRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(instrumentId)
            .accountId(accountId == null ? "TEST-001" : accountId)
            .timestamp(System.nanoTime());
        int stream = routeStream(accountId, false);
        Publication target = targetPublication(stream, false);
        if (target == null) {
            return new Result(false, 0);
        }
        long position = target.offer(buffer, 0, encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        return new Result(position > 0, position);
    }

    public boolean cancelConnected() {
        return enabled() && cancelPublication != null
            && (cancelPublication.isConnected() || cancelPublications.values().stream().anyMatch(Publication::isConnected));
    }

    private int routeStream(String accountId, boolean order) {
        if (jdbc == null || accountId == null || accountId.isBlank() || aeron == null) {
            return order ? AeronStreams.ORDER_REQUEST : AeronStreams.CANCEL_REQUEST;
        }
        try {
            Integer stream = jdbc.queryForObject(order
                    ? "SELECT order_stream FROM order_routes WHERE account_id=? AND status='ACTIVE'"
                    : "SELECT cancel_stream FROM order_routes WHERE account_id=? AND status='ACTIVE'",
                Integer.class, accountId);
            return stream == null || stream <= 0
                ? (order ? AeronStreams.ORDER_REQUEST : AeronStreams.CANCEL_REQUEST) : stream;
        } catch (RuntimeException ex) {
            return order ? AeronStreams.ORDER_REQUEST : AeronStreams.CANCEL_REQUEST;
        }
    }

    private Publication targetPublication(int stream, boolean order) {
        if (aeron == null) {
            return null;
        }
        if (order && stream == AeronStreams.ORDER_REQUEST) {
            return publication;
        }
        if (!order && stream == AeronStreams.CANCEL_REQUEST) {
            return cancelPublication;
        }
        Map<Integer, Publication> cache = order ? orderPublications : cancelPublications;
        try {
            return cache.computeIfAbsent(stream, key -> aeron.addPublication(AeronStreams.CHANNEL, key));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @PreDestroy
    public void stop() {
        if (publication != null) {
            publication.close();
        }
        if (cancelPublication != null) {
            cancelPublication.close();
        }
        if (aeron != null) {
            aeron.close();
        }
    }

    public record Result(boolean published, long position) {
    }
}
