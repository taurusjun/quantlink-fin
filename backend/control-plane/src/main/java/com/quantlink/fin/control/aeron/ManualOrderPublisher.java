package com.quantlink.fin.control.aeron;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.sbe.CancelRequestV2Encoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestV2Encoder;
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

    private record RouteInfo(String orderChannel, int orderStream,
                             String cancelChannel, int cancelStream,
                             String agentId, String routeId,
                             long fencingToken, String venueId) {
    }
    private final Map<String, Publication> orderPublications = new ConcurrentHashMap<>();
    private final Map<String, Publication> cancelPublications = new ConcurrentHashMap<>();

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
            log.info("manual order Aeron bridge disabled", QuantLinkLog.event("fin.control.order.manual_order_publisher"));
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
                AeronStreams.CHANNEL, AeronStreams.ORDER_REQUEST, QuantLinkLog.event("fin.control.order.manual_order_publisher"));
        } catch (Exception ex) {
            log.warn("manual order Aeron bridge unavailable", QuantLinkLog.event("fin.control.order.manual_order_publisher"), ex);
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
        if (route == null) {
            log.error("no RUNNING ORS route for account={}", accountId, QuantLinkLog.event("fin.control.order.manual_order_publisher"));
            return new Result(false, 0);
        }
        Map<String, Object> order = routeMapper.findOrder(clientOrderId);
        long deploymentId = order == null ? 0 : number(order.get("deployment_id"));
        long deploymentGeneration = order == null ? 0 : number(order.get("deployment_generation"));
        long orderEpoch = order == null ? 0 : number(order.get("order_epoch"));
        OrderRequestV2Encoder encoder = new OrderRequestV2Encoder()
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
            .strategyKey(strategyKey == null ? "" : strategyKey)
            .counterpartyId(route.venueId())
            .deploymentId(deploymentId)
            .deploymentGeneration(deploymentGeneration)
            .orderEpoch(orderEpoch)
            .environment("SHADOW");
        Publication target = targetPublication(route.orderChannel(), route.orderStream(), true);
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
        RouteInfo cancelRoute = routeInfo(accountId);
        if (cancelRoute == null) {
            log.error("no RUNNING ORS route for cancel account={}", accountId, QuantLinkLog.event("fin.control.order.manual_order_publisher"));
            return new Result(false, 0);
        }
        CancelRequestV2Encoder encoder = new CancelRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(clientOrderId)
            .instrumentId(instrumentId)
            .accountId(accountId == null ? "TEST-001" : accountId)
            .timestamp(System.nanoTime())
            .requestId(java.util.UUID.randomUUID().toString())
            .counterpartyId(cancelRoute.venueId())
            .environment("SHADOW");
        Publication target = targetPublication(cancelRoute.cancelChannel(),
            cancelRoute.cancelStream(), false);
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

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

    private RouteInfo routeInfo(String accountId) {
        if (routeMapper == null || accountId == null || accountId.isBlank() || aeron == null) {
            return null;
        }
        try {
            var row = routeMapper.findRunningRoute(accountId);
            if (row == null) return null;
            int order = ((Number) row.get("order_stream")).intValue();
            int cancel = ((Number) row.get("cancel_stream")).intValue();
            if (order <= 0 || cancel <= 0) return null;
            String venue = String.valueOf(row.get("venue_id"));
            String orderChannel = String.valueOf(row.get("order_channel"));
            String cancelChannel = String.valueOf(row.get("cancel_channel"));
            if (orderChannel.isBlank() || cancelChannel.isBlank()) return null;
            return new RouteInfo(orderChannel, order, cancelChannel, cancel,
                String.valueOf(row.get("agent_id")), String.valueOf(row.get("route_id")),
                ((Number) row.get("fencing_token")).longValue(), venue);
        } catch (RuntimeException ex) {
            log.error("route lookup failed account={}", accountId, QuantLinkLog.event("fin.control.order.manual_order_publisher"), ex);
            return null;
        }
    }

    private Publication targetPublication(String channel, int stream, boolean order) {
        if (aeron == null) {
            return null;
        }
        String key = channel + "|" + stream;
        if (order && AeronStreams.CHANNEL.equals(channel) && stream == AeronStreams.ORDER_REQUEST) {
            return publication;
        }
        if (!order && AeronStreams.CHANNEL.equals(channel) && stream == AeronStreams.CANCEL_REQUEST) {
            return cancelPublication;
        }
        Map<String, Publication> cache = order ? orderPublications : cancelPublications;
        try {
            return cache.computeIfAbsent(key, ignored -> aeron.addPublication(channel, stream));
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
