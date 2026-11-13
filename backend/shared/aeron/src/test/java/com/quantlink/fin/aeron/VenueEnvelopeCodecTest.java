package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.OrderStatus;
import com.quantlink.fin.sbe.OrderUpdateV2Encoder;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TradeV2Encoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VenueEnvelopeCodecTest {
    @Test
    void marketDataEnvelopeKeepsVenueSessionAndSequence() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        var encoder = new com.quantlink.fin.sbe.MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .timestamp(123)
            .lastPrice(918.42)
            .volume(7)
            .openInterest(11)
            .synthetic((short) 0)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .seq(9)
            .publishTime(456)
            .environment("SHADOW")
            .replayEpoch(0)
            .replaySessionId("")
            .recordingId(0)
            .framePosition(0)
            .engineId("");
        encoder.bidsCount(1).next().price(918.40).qty(2);
        encoder.asksCount(1).next().price(918.44).qty(3);

        MarketDataEnvelope envelope = MarketDataCodec.decodeEnvelope(buffer, 0);
        assertEquals("SIMNOW", envelope.venueId());
        assertEquals("SHFE", envelope.exchange());
        assertEquals("au2612", envelope.instrumentId());
        assertEquals(77, envelope.sourceSessionId());
        assertEquals(3, envelope.sourcePublicationEpoch());
        assertEquals(9, envelope.seq());
        assertEquals("SHADOW", envelope.environment());
        assertEquals(918.42, envelope.lastPrice());
        assertEquals(2, envelope.bidQtys()[0]);

        // Legacy decode remains available and does not lose prices.
        assertEquals(918.40, MarketDataCodec.decodeV2(buffer, 0).bidPrices()[0]);
        assertThrows(IllegalArgumentException.class,
            () -> new MarketDataEnvelope("", "SHFE", "au2612", 1, 1, 1,
                1, 1, "SHADOW", 0, "", 0, 0, "", false, 1, 1, 1,
                new double[]{1}, new int[]{1}, new double[]{1}, new int[]{1}));
    }

    @Test
    void orderUpdateEnvelopeKeepsIdentityAndFencingContext() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        new OrderUpdateV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(42)
            .exchangeOrderId("118156")
            .status(OrderStatus.FILLED)
            .filledQty(1)
            .remainingQty(0)
            .avgPrice(918.4)
            .reason("")
            .timestamp(123)
            .requestId("req-1")
            .strategyKey("TEST-STRAT-HEDGE-01")
            .sequence(2)
            .accountId("TEST-001")
            .bookId("book-1")
            .deploymentId(8)
            .deploymentGeneration(3)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .routeId("ors-simnow-test-001")
            .orderEpoch(9)
            .fencingToken(1001)
            .environment("SHADOW")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .eventTime(456);

        OrderUpdateEnvelope update = VenueExecutionCodec.decodeOrderUpdate(buffer, 0);
        assertEquals("SIMNOW", update.venueId());
        assertEquals("TEST-001", update.accountId());
        assertEquals(42, update.clientOrderId());
        assertEquals("118156", update.exchangeOrderId());
        assertEquals("FILLED", update.status());
        assertEquals(1001, update.fencingToken());
        assertEquals(77, update.sourceSessionId());
    }

    @Test
    void tradeEnvelopeKeepsTradeIdAndFee() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        new TradeV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .tradeId("venue-1:trade-1")
            .clientOrderId(42)
            .instrumentId("au2612")
            .side(Side.SELL)
            .price(918.4)
            .qty(1)
            .timestamp(123)
            .requestId("req-1")
            .strategyKey("TEST-STRAT-HEDGE-01")
            .accountId("TEST-001")
            .bookId("book-1")
            .deploymentId(8)
            .deploymentGeneration(3)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .routeId("ors-simnow-test-001")
            .orderEpoch(9)
            .fencingToken(1001)
            .environment("SHADOW")
            .fee(1.25)
            .sourceSessionId(77)
            .sourcePublicationEpoch(3);

        TradeEnvelope trade = VenueExecutionCodec.decodeTrade(buffer, 0);
        assertEquals("SIMNOW", trade.venueId());
        assertEquals("venue-1:trade-1", trade.tradeId());
        assertEquals("SELL", trade.side());
        assertEquals(1.25, trade.fee());
        assertTrue(trade.qty() > 0);
    }
}
