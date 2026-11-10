package com.quantlink.fin.sim;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestV2Decoder;
import com.quantlink.fin.sbe.OrderRequestV2Encoder;
import com.quantlink.fin.sbe.OrderStatus;
import com.quantlink.fin.sbe.OrderType;
import com.quantlink.fin.sbe.OrderUpdateDecoder;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.OrderUpdateV2Encoder;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TimeInForce;
import com.quantlink.fin.sbe.TradeV2Encoder;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

public final class SimOrderCodec {
    private static final java.util.concurrent.atomic.AtomicLong FILL_SEQ =
        new java.util.concurrent.atomic.AtomicLong();

    private SimOrderCodec() {
    }

    public static int encodeRequest(SimOrderRequest request, MutableDirectBuffer buffer, int offset) {
        OrderRequestV2Encoder encoder = new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .clientOrderId(request.clientOrderId())
            .instrumentId(request.instrumentId())
            .side(request.side() == SimSide.BUY ? Side.BUY : Side.SELL)
            .offsetFlag(offset(request.offset()))
            .orderType(request.market() ? OrderType.MARKET : OrderType.LIMIT)
            .timeInForce(tif(request.timeInForce()))
            .price(request.price())
            .qty(request.qty())
            .accountId(request.accountId() == null || request.accountId().isBlank()
                ? "SIM" : request.accountId())
            .strategyId(0)
            .timestamp(System.currentTimeMillis() * 1_000_000L)
            .requestId(request.requestId())
            .strategyKey(request.strategyKey());
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    public static SimOrderRequest decodeRequest(DirectBuffer buffer, int offset, int length) {
        OrderRequestV2Decoder decoder = new OrderRequestV2Decoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        return new SimOrderRequest(
            decoder.clientOrderId(), decoder.instrumentId(),
            decoder.side() == Side.BUY ? SimSide.BUY : SimSide.SELL,
            decoder.price(), decoder.qty(),
            decoder.orderType() == OrderType.MARKET,
            toTif(decoder.timeInForce()), decoder.requestId(), decoder.strategyKey(),
            decoder.accountId(), offset(decoder.offsetFlag()),
            decoder.targetAgentId(), decoder.fencingToken());
    }

    public static int encodeUpdate(SimOrderUpdate update, long sequence,
                                   MutableDirectBuffer buffer, int offset) {
        return encodeUpdate(update, sequence, buffer, offset, "", "", "SHADOW");
    }

    public static int encodeUpdate(SimOrderUpdate update, long sequence,
                                   MutableDirectBuffer buffer, int offset,
                                   String accountId, String counterpartyId, String environment) {
        return encodeUpdate(update, sequence, buffer, offset, accountId, counterpartyId,
            environment, 0, 0, 0, "");
    }

    /** P0-05: echo the deployment context so the consumer can fence stale updates. */
    public static int encodeUpdate(SimOrderUpdate update, long sequence,
                                   MutableDirectBuffer buffer, int offset,
                                   String accountId, String counterpartyId, String environment,
                                   long deploymentId, long deploymentGeneration,
                                   long orderEpoch, String routeId) {
        OrderUpdateV2Encoder encoder = new OrderUpdateV2Encoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .clientOrderId(update.clientOrderId())
            .exchangeOrderId("SIM-" + update.clientOrderId())
            .status(status(update.status()))
            .filledQty(update.filledQty())
            .remainingQty(update.remainingQty())
            .avgPrice(update.avgPrice())
            .reason(update.status() == SimOrderStatus.OPEN ? "ACCEPTED" : update.reason())
            .timestamp(System.currentTimeMillis() * 1_000_000L)
            .requestId(update.requestId())
            .strategyKey(update.strategyKey())
            .sequence(sequence)
            .accountId(accountId == null ? "" : accountId)
            .counterpartyId(counterpartyId == null ? "" : counterpartyId)
            .deploymentId(deploymentId)
            .deploymentGeneration(deploymentGeneration)
            .orderEpoch(orderEpoch)
            .routeId(routeId == null ? "" : routeId)
            .environment(environment == null ? "SHADOW" : environment);
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    public static SimOrderUpdate decodeUpdate(DirectBuffer buffer, int offset, int length) {
        OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        return new SimOrderUpdate(
            decoder.clientOrderId(),
            "",
            SimSide.BUY,
            toStatus(decoder.status()),
            decoder.filledQty(),
            decoder.remainingQty(),
            decoder.avgPrice(),
            decoder.reason(),
            decoder.requestId(),
            decoder.strategyKey()
        );
    }

    public static int encodeTrade(SimFill fill, MutableDirectBuffer buffer, int offset) {
        return encodeTrade(fill, buffer, offset, "", "", "SHADOW");
    }

    public static int encodeTrade(SimFill fill, MutableDirectBuffer buffer, int offset,
                                  String accountId, String counterpartyId, String environment) {
        return encodeTrade(fill, buffer, offset, accountId, counterpartyId, environment, 0, 0, 0, "");
    }

    public static int encodeTrade(SimFill fill, MutableDirectBuffer buffer, int offset,
                                  String accountId, String counterpartyId, String environment,
                                  long deploymentId, long deploymentGeneration,
                                  long orderEpoch, String routeId) {
        TradeV2Encoder encoder = new TradeV2Encoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .tradeId("TR-" + Long.toString(fill.clientOrderId(), 36) + "-"
                + Long.toString(System.currentTimeMillis(), 36) + "-"
                + Long.toString(FILL_SEQ.incrementAndGet(), 36))
            .clientOrderId(fill.clientOrderId())
            .instrumentId(fill.instrumentId())
            .side(fill.side() == SimSide.BUY ? Side.BUY : Side.SELL)
            .price(fill.price())
            .qty(fill.qty())
            .timestamp(fill.timestampNanos())
            .requestId(fill.requestId())
            .strategyKey(fill.strategyKey())
            .accountId(accountId == null ? "" : accountId)
            .counterpartyId(counterpartyId == null ? "" : counterpartyId)
            .deploymentId(deploymentId)
            .deploymentGeneration(deploymentGeneration)
            .orderEpoch(orderEpoch)
            .routeId(routeId == null ? "" : routeId)
            .environment(environment == null ? "SHADOW" : environment);
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    private static Offset offset(String value) {
        if ("CLOSE".equalsIgnoreCase(value)) return Offset.CLOSE;
        if ("CLOSE_TODAY".equalsIgnoreCase(value)) return Offset.CLOSE_TODAY;
        if ("CLOSE_YESTERDAY".equalsIgnoreCase(value)) return Offset.CLOSE_YESTERDAY;
        return Offset.OPEN;
    }

    private static String offset(Offset value) {
        return switch (value) {
            case CLOSE -> "CLOSE";
            case CLOSE_TODAY -> "CLOSE_TODAY";
            case CLOSE_YESTERDAY -> "CLOSE_YESTERDAY";
            default -> "OPEN";
        };
    }

    private static TimeInForce tif(SimTimeInForce tif) {
        return switch (tif) {
            case DAY -> TimeInForce.DAY;
            case FAK -> TimeInForce.FAK;
            case FOK -> TimeInForce.FOK;
            case IOC -> TimeInForce.IOC;
            default -> throw new IllegalArgumentException("unsupported time in force: " + tif);
        };
    }

    private static SimTimeInForce toTif(TimeInForce tif) {
        return switch (tif) {
            case DAY -> SimTimeInForce.DAY;
            case FAK -> SimTimeInForce.FAK;
            case FOK -> SimTimeInForce.FOK;
            case IOC -> SimTimeInForce.IOC;
            default -> throw new IllegalArgumentException("unsupported time in force: " + tif);
        };
    }

    private static OrderStatus status(SimOrderStatus status) {
        return switch (status) {
            case NEW -> OrderStatus.NEW;
            case OPEN -> OrderStatus.NEW;
            case PARTIAL -> OrderStatus.PARTIAL;
            case FILLED -> OrderStatus.FILLED;
            case CANCELED -> OrderStatus.CANCELED;
            case REJECTED -> OrderStatus.REJECTED;
            default -> throw new IllegalArgumentException("unsupported status: " + status);
        };
    }

    private static SimOrderStatus toStatus(OrderStatus status) {
        return switch (status) {
            case NEW -> SimOrderStatus.OPEN;
            case ACK -> SimOrderStatus.OPEN;
            case PARTIAL -> SimOrderStatus.PARTIAL;
            case FILLED -> SimOrderStatus.FILLED;
            case CANCELED -> SimOrderStatus.CANCELED;
            case REJECTED -> SimOrderStatus.REJECTED;
            default -> throw new IllegalArgumentException("unsupported status: " + status);
        };
    }
}
