package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MarketDataV2Encoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketDataCodecTest {
    @Test
    void roundTripWithDepth() {
        MarketDataMessage message = new MarketDataMessage(
            "au2612",
            1_760_000_000_000_000_000L,
            918.42,
            12345,
            6789.0,
            new double[]{918.40, 918.38, 0, 0, 0},
            new int[]{5, 7, 0, 0, 0},
            new double[]{918.44, 918.46, 0, 0, 0},
            new int[]{4, 9, 0, 0, 0},
            false
        );
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        int length = MarketDataCodec.encode(message, buffer, 0);
        assertTrue(length > 0);

        MarketDataMessage decoded = MarketDataCodec.decode(buffer, 0, length);
        assertEquals(message.instrumentId(), decoded.instrumentId());
        assertEquals(message.timestampNanos(), decoded.timestampNanos());
        assertEquals(message.lastPrice(), decoded.lastPrice(), 1e-9);
        assertEquals(message.volume(), decoded.volume());
        assertArrayEquals(message.bidPrices(), decoded.bidPrices());
        assertArrayEquals(message.bidQtys(), decoded.bidQtys());
        assertArrayEquals(message.askPrices(), decoded.askPrices());
        assertArrayEquals(message.askQtys(), decoded.askQtys());
        assertEquals(message.synthetic(), decoded.synthetic());
    }

    @Test
    void encodesAndDecodesVenueMarketDataV2() {
        MarketDataMessage message = new MarketDataMessage(
            "au2612", 1_760_000_000_000_000_000L, 918.42, 1, 2,
            new double[]{918.40}, new int[]{5}, new double[]{918.44}, new int[]{4}, true);
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        int length = MarketDataCodec.encodeV2(message, "SIMVENUE", "SHFE",
            1, 99, 7, 1_760_000_000_000_000_100L, "SHADOW", buffer, 0);
        MarketDataMessage decoded = MarketDataCodec.decode(buffer, 0, length);
        assertEquals("au2612", decoded.instrumentId());
        assertEquals(918.40, decoded.bidPrices()[0], 1e-9);
        assertEquals(5, decoded.bidQtys()[0]);
        assertTrue(decoded.synthetic());
    }

    @Test
    void decodesCtpMarketDataV2() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        var encoder = new MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .timestamp(1_760_000_000_000_000_000L)
            .lastPrice(918.42)
            .volume(12345)
            .openInterest(6789)
            .synthetic((short) 0)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .seq(42)
            .publishTime(1_760_000_000_000_000_100L)
            .environment("SHADOW")
            .replayEpoch(0)
            .replaySessionId("")
            .recordingId(0)
            .framePosition(0)
            .engineId("");
        encoder.bidsCount(1).next().price(918.40).qty(5);
        encoder.asksCount(1).next().price(918.44).qty(4);

        MarketDataMessage decoded = MarketDataCodec.decode(buffer, 0, buffer.capacity());
        assertEquals("au2612", decoded.instrumentId());
        assertEquals(918.42, decoded.lastPrice(), 1e-9);
        assertEquals(918.40, decoded.bidPrices()[0], 1e-9);
        assertEquals(5, decoded.bidQtys()[0]);
    }
}
