package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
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

    private record RouteInfo(int orderStream, int cancelStream, String agentId,
                             String routeId, long fencingToken, String venueId) {
    }
    private final Map<Integer, Publication> orderPublications = new ConcurrentHashMap<>();
    private final Map<Integer, Publication> cancelPublications = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private AeronOrderMapper routeMapper;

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
        return publish(clientOrderId, accountId, instrumentId, side, offset, price, qty, "DAY");
    }

    public Result publish(long clientOrderId, String accountId, String instrumentId,
                          String side, String offset, double price, int qty,
                          String timeInForce) {
        return publish(clientOrderId, accountId, instrumentId, side, offset, price, qty,
            timeInForce, java.util.UUID.randomUUID().toString(), "");
    }

    public Result publish(long clientOrderId, String accountId, String instrumentId,
                          String side, String offset, double price, int qty,
                          String timeInForce, String requestId, String strategyKey) {
        if (!enabled()) {
            return new Result(false, 0);
        }
        RouteInfo route = routeInfo(accountId);
        OrderRequestEncoder encoder = new OrderRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(instrumentId)
            .side("B".equalsIgnoreCase(side) ? Side.BUY : Side.SELL)
            .offsetFlag(offset(offset))
            .orderType(OrderType.LIMIT)
            .timeInForce(tif(timeInForce))
            .price(price)
            .qty(qty)
            .accountId(accountId == null ? "TEST-001" : accountId)
            .strategyId(0)
            .timestamp(System.nanoTime())
            .targetAgentId(route.agentId())
            .routeId(route.routeId())
            .fencingToken(route.fencingToken())
            .requestId(requestId == null ? "" : requestId)
            .strategyKey(strategyKey == null ? "" : strategyKey);
        Publication target = targetPublication(route.orderStream(), true);
        if (target == null || !target.isConnected()) {
            return new Result(false, 0);
        }
        long position = target.offer(buffer, 0, encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        return new Result(position > 0, position);
    }

    private static TimeInForce tif(String value) {
        if (value == null) return TimeInForce.DAY;
        return switch (value.toUpperCase()) {
            case "FAK" -> TimeInForce.FAK;
            case "FOK" -> TimeInForce.FOK;
            case "IOC" -> TimeInForce.IOC;
            default -> TimeInForce.DAY;
        };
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
            .timestamp(System.nanoTime())
            .requestId(java.util.UUID.randomUUID().toString());
        Publication target = targetPublication(routeInfo(accountId).cancelStream(), false);
        if (target == null || !target.isConnected()) {
            return new Result(false, 0);
        }
        long position = target.offer(buffer, 0, encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH);
        return new Result(position > 0, position);
    }

    public boolean cancelConnected() {
        return enabled() && cancelPublication != null
            && (cancelPublication.isConnected() || cancelPublications.values().stream().anyMatch(Publication::isConnected));
    }

    private RouteInfo routeInfo(String accountId) {
        if (routeMapper == null || accountId == null || accountId.isBlank() || aeron == null) {
            return new RouteInfo(AeronStreams.ORDER_REQUEST, AeronStreams.CANCEL_REQUEST,
                "legacy", "legacy", 0L, "SIM");
        }
        try {
            var row = routeMapper.findRunningRoute(accountId);
            if (row == null) {
                return new RouteInfo(AeronStreams.ORDER_REQUEST, AeronStreams.CANCEL_REQUEST,
                    "legacy", "legacy", 0L, "SIM");
            }
            int order = ((Number) row.get("order_stream")).intValue();
            int cancel = ((Number) row.get("cancel_stream")).intValue();
            String venue = row.get("venue_id") == null ? "SIM" : String.valueOf(row.get("venue_id"));
            return new RouteInfo(order > 0 ? order : AeronStreams.ORDER_REQUEST,
                cancel > 0 ? cancel : AeronStreams.CANCEL_REQUEST,
                String.valueOf(row.get("agent_id")), String.valueOf(row.get("route_id")),
                ((Number) row.get("fencing_token")).longValue(), venue);
        } catch (RuntimeException ex) {
            return new RouteInfo(AeronStreams.ORDER_REQUEST, AeronStreams.CANCEL_REQUEST,
                "legacy", "legacy", 0L, "SIM");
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
