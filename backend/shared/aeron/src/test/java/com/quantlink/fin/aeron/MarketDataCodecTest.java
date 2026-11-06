package com.quantlink.fin.aeron;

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
}
