package com.quantlink.fin.indicator.slice;

import com.quantlink.fin.sbe.MarketDataV2Encoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SbeMarketEventDecoderTest {
    @Test
    void decodesMarketDataV2VenueAndSeq() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        var encoder = new MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612").timestamp(1_700_000_000_000_000_000L)
            .lastPrice(918.42).volume(1).openInterest(2).synthetic((short) 0)
            .counterpartyId("SIMNOW").exchange("SHFE")
            .sourceSessionId(7).sourcePublicationEpoch(3).seq(42)
            .publishTime(1).environment("SHADOW").replayEpoch(0)
            .replaySessionId("").recordingId(0).framePosition(0).engineId("");
        encoder.bidsCount(0);
        encoder.asksCount(0);

        MarketEvent event = new SbeMarketEventDecoder("SIMVENUE", "SHFE")
            .decode(buffer, 0, buffer.capacity(), 1000, 100, 7);
        assertNotNull(event);
        assertEquals("SIMNOW", event.counterpartyId());
        assertEquals("SHFE", event.exchange());
        assertEquals("au2612", event.instrumentId());
        assertEquals(42, event.seq());
        assertEquals(1000, event.position());
        assertEquals(100, event.frameLength());
        assertEquals(918.42, event.close(), 1e-9);
    }
}
