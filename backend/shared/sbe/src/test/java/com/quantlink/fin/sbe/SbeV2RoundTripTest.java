package com.quantlink.fin.sbe;

import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SbeV2RoundTripTest {
    @Test
    void orderRequestV2RoundTripKeepsContext() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
        new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(42)
            .instrumentId("ag2612")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(11800)
            .qty(2)
            .accountId("SIMVENUE-001")
            .strategyId(0)
            .timestamp(1_760_000_000_000_000_000L)
            .targetAgentId("agent-simvenue-01")
            .routeId("ors-simvenue-001")
            .fencingToken(7)
            .requestId("req-v2")
            .strategyKey("PAIR-SIMVENUE-MW9C01BR")
            .bookId("book-1")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(25)
            .deploymentGeneration(3)
            .orderEpoch(9)
            .environment("SHADOW");

        OrderRequestV2Decoder decoder = new OrderRequestV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(OrderRequestV2Encoder.TEMPLATE_ID, decoder.sbeTemplateId());
        assertEquals(42, decoder.clientOrderId());
        assertEquals("ag2612", decoder.instrumentId());
        assertEquals(7, decoder.fencingToken());
        assertEquals(25, decoder.deploymentId());
        assertEquals(3, decoder.deploymentGeneration());
        assertEquals(9, decoder.orderEpoch());
    }

    @Test
    void v1OrderRequestRemainsReadable() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
        new OrderRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(43)
            .instrumentId("au2612")
            .side(Side.SELL)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(874)
            .qty(1)
            .accountId("SIMVENUE-001")
            .strategyId(0)
            .timestamp(1)
            .targetAgentId("agent-simvenue-01")
            .routeId("ors-simvenue-001")
            .fencingToken(7)
            .requestId("req-v1")
            .strategyKey("PAIR-SIMVENUE-MW9C01BR")
            .bookId("book-1")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(25)
            .deploymentGeneration(3)
            .orderEpoch(9)
            .environment("SHADOW");

        OrderRequestDecoder decoder = new OrderRequestDecoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(OrderRequestEncoder.TEMPLATE_ID, decoder.sbeTemplateId());
        assertEquals(43, decoder.clientOrderId());
        assertEquals("au2612", decoder.instrumentId());
    }
}
