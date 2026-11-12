package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.MarketDataV2Decoder;
import com.quantlink.fin.sbe.MarketDataV2Encoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VenueEnvelopeValidatorTest {
    private static UnsafeBuffer marketData(String venue, long session, long epoch, long seq) {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
        MarketDataV2Encoder encoder = new MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .timestamp(1)
            .lastPrice(1)
            .volume(1)
            .openInterest(1)
            .synthetic((short) 0)
            .counterpartyId(venue)
            .exchange("SHFE")
            .sourceSessionId(session)
            .sourcePublicationEpoch(epoch)
            .seq(seq)
            .publishTime(1)
            .environment("SHADOW")
            .replayEpoch(0)
            .replaySessionId("")
            .recordingId(0)
            .framePosition(0)
            .engineId("");
        encoder.bidsCount(0);
        encoder.asksCount(0);
        return buffer;
    }

    private static MarketDataV2Decoder decode(UnsafeBuffer buffer) {
        return new MarketDataV2Decoder().wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
    }

    @Test
    void acceptsCompleteEnvelope() {
        assertDoesNotThrow(() -> VenueEnvelopeValidator.requireMarketDataV2(
            decode(marketData("SIMNOW", 77, 3, 1))));
    }

    @Test
    void rejectsMissingVenue() {
        assertThrows(IllegalArgumentException.class, () ->
            VenueEnvelopeValidator.requireMarketDataV2(decode(marketData("", 77, 3, 1))));
    }

    @Test
    void rejectsMissingSessionEpochSeq() {
        assertThrows(IllegalArgumentException.class, () ->
            VenueEnvelopeValidator.requireMarketDataV2(decode(marketData("SIMNOW", 0, 3, 1))));
        assertThrows(IllegalArgumentException.class, () ->
            VenueEnvelopeValidator.requireMarketDataV2(decode(marketData("SIMNOW", 77, 0, 1))));
        assertThrows(IllegalArgumentException.class, () ->
            VenueEnvelopeValidator.requireMarketDataV2(decode(marketData("SIMNOW", 77, 3, 0))));
    }
}
