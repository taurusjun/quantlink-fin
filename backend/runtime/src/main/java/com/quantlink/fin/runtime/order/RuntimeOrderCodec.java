package com.quantlink.fin.runtime.order;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.Offset;
import com.quantlink.fin.sbe.OrderRequestEncoder;
import com.quantlink.fin.sbe.OrderStatus;
import com.quantlink.fin.sbe.OrderType;
import com.quantlink.fin.sbe.OrderUpdateDecoder;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TimeInForce;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

public final class RuntimeOrderCodec {
    public record OrderUpdateEvent(
        long clientOrderId,
        String status,
        int filledQty,
        int remainingQty,
        double avgPrice,
        String reason
    ) {
    }

    private RuntimeOrderCodec() {
    }

    public static int encode(OrderIntent intent, MutableDirectBuffer buffer, int offset) {
        OrderRequestEncoder encoder = new OrderRequestEncoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .clientOrderId(System.nanoTime())
            .instrumentId(intent.instrumentId())
            .side(intent.side() == com.quantlink.fin.runtime.order.Side.BUY ? Side.BUY : Side.SELL)
            .offsetFlag(Offset.OPEN)
            .orderType(intent.market() ? OrderType.MARKET : OrderType.LIMIT)
            .timeInForce(tif(intent.timeInForce()))
            .price(intent.price())
            .qty(intent.qty())
            .accountId("SIM")
            .strategyId(0)
            .timestamp(System.nanoTime())
            .requestId(java.util.UUID.randomUUID().toString())
            .strategyKey(intent.strategyId());
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    public static OrderUpdateEvent decodeUpdate(DirectBuffer buffer, int offset, int length) {
        OrderUpdateDecoder decoder = new OrderUpdateDecoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        return new OrderUpdateEvent(
            decoder.clientOrderId(),
            decoder.status().name(),
            decoder.filledQty(),
            decoder.remainingQty(),
            decoder.avgPrice(),
            decoder.reason()
        );
    }

    private static TimeInForce tif(com.quantlink.fin.runtime.order.TimeInForce tif) {
        return switch (tif) {
            case DAY -> TimeInForce.DAY;
            case FAK -> TimeInForce.FAK;
            case FOK -> TimeInForce.FOK;
            case IOC -> TimeInForce.IOC;
        };
    }
}
