package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.VenueSessionDecoder;
import com.quantlink.fin.sbe.VenueSessionEncoder;
import org.agrona.DirectBuffer;

import java.util.LinkedHashMap;
import java.util.Map;

/** Decodes VenueSession frames into the runtime session envelope. */
public final class VenueSessionCodec {
    private VenueSessionCodec() {
    }

    public static VenueSessionEnvelope decode(DirectBuffer buffer, int offset) {
        MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
        if (header.templateId() != VenueSessionEncoder.TEMPLATE_ID) {
            throw new IllegalArgumentException("expected VenueSession, template="
                + header.templateId());
        }
        VenueSessionDecoder decoder = new VenueSessionDecoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        VenueEnvelopeValidator.requireVenueSession(decoder);
        Map<Integer, Long> lastSeq = new LinkedHashMap<>();
        for (VenueSessionDecoder.LastSeqByStreamDecoder seq : decoder.lastSeqByStream()) {
            lastSeq.put((int) seq.streamId(), seq.lastSeq());
        }
        return new VenueSessionEnvelope(
            decoder.counterpartyId(),
            decoder.accountId(),
            decoder.orsId(),
            decoder.sourceSessionId(),
            decoder.sourcePublicationEpoch(),
            decoder.fencingToken(),
            decoder.tradingDay(),
            decoder.loginState().name(),
            decoder.settlementState().name(),
            decoder.leaseExpiry(),
            decoder.adapterSessionId(),
            decoder.state().name(),
            decoder.reason(),
            decoder.timestamp(),
            lastSeq);
    }
}
