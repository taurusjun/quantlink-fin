package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MarketDataV2Decoder;
import com.quantlink.fin.sbe.VenueSessionDecoder;

/**
 * Fail-closed validation for venue-scoped envelopes.
 *
 * <p>An empty or zero identity/session field must never be treated as a
 * default venue, session, or stream. The decoder is validated before the
 * message is routed or applied.</p>
 */
public final class VenueEnvelopeValidator {
    private VenueEnvelopeValidator() {
    }

    public static void requireMarketDataV2(MarketDataV2Decoder d) {
        requireText(d.counterpartyId(), "counterpartyId/venueId");
        requireText(d.instrumentId(), "instrumentId");
        requireText(d.exchange(), "exchange");
        requireText(d.environment(), "environment");
        if (d.sourceSessionId() <= 0) {
            throw new IllegalArgumentException("sourceSessionId must be > 0");
        }
        if (d.sourcePublicationEpoch() <= 0) {
            throw new IllegalArgumentException("sourcePublicationEpoch must be > 0");
        }
        if (d.seq() <= 0) {
            throw new IllegalArgumentException("seq must start at 1");
        }
        if (d.replayEpoch() > 0 || "REPLAY".equals(d.environment())) {
            if (d.replayEpoch() <= 0) {
                throw new IllegalArgumentException("replayEpoch is required for REPLAY");
            }
            requireText(d.replaySessionId(), "replaySessionId");
            requireText(d.engineId(), "engineId");
            if (d.recordingId() <= 0) {
                throw new IllegalArgumentException("recordingId must be > 0 for replay");
            }
        }
    }

    public static void requireVenueSession(VenueSessionDecoder d) {
        requireText(d.counterpartyId(), "counterpartyId/venueId");
        requireText(d.accountId(), "accountId");
        requireText(d.orsId(), "orsId");
        requireText(d.tradingDay(), "tradingDay");
        if (d.sourceSessionId() <= 0) {
            throw new IllegalArgumentException("sourceSessionId must be > 0");
        }
        if (d.sourcePublicationEpoch() <= 0) {
            throw new IllegalArgumentException("sourcePublicationEpoch must be > 0");
        }
        var streams = d.lastSeqByStream();
        if (streams.count() == 0) {
            throw new IllegalArgumentException("lastSeqByStream must not be empty");
        }
        for (var it = streams.iterator(); it.hasNext(); ) {
            var stream = it.next();
            if (stream.streamId() <= 0) {
                throw new IllegalArgumentException("streamId must be > 0");
            }
            if (stream.lastSeq() < 0) {
                throw new IllegalArgumentException("lastSeq must be >= 0");
            }
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
    }
}
