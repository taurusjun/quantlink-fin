package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MarketDataDecoder;
import com.quantlink.fin.sbe.MarketDataEncoder;
import com.quantlink.fin.sbe.MarketDataV2Decoder;
import com.quantlink.fin.sbe.MarketDataV2Encoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

public final class MarketDataCodec {
    private static final int DEPTH = 5;

    private MarketDataCodec() {
    }

    public static int encode(MarketDataMessage m, MutableDirectBuffer buffer, int offset) {
        MarketDataEncoder encoder = new MarketDataEncoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .instrumentId(m.instrumentId())
            .timestamp(m.timestampNanos())
            .lastPrice(m.lastPrice())
            .volume(m.volume())
            .openInterest(m.openInterest())
            .synthetic((short) (m.synthetic() ? 1 : 0));

        MarketDataEncoder.BidsEncoder bids = encoder.bidsCount(DEPTH);
        for (int i = 0; i < DEPTH; i++) {
            bids.next().price(price(m.bidPrices(), i)).qty(qty(m.bidQtys(), i));
        }
        MarketDataEncoder.AsksEncoder asks = encoder.asksCount(DEPTH);
        for (int i = 0; i < DEPTH; i++) {
            asks.next().price(price(m.askPrices(), i)).qty(qty(m.askQtys(), i));
        }
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    public static int encodeV2(MarketDataMessage m, String venueId, String exchange,
                               long sourceSessionId, long sourcePublicationEpoch, long seq,
                               long publishTime, String environment,
                               MutableDirectBuffer buffer, int offset) {
        return encodeV2(m, venueId, exchange, sourceSessionId, sourcePublicationEpoch, seq,
            publishTime, environment, 0, "", 0, 0, "", buffer, offset);
    }

    public static int encodeV2(MarketDataMessage m, String venueId, String exchange,
                               long sourceSessionId, long sourcePublicationEpoch, long seq,
                               long publishTime, String environment,
                               long replayEpoch, String replaySessionId, long recordingId,
                               long framePosition, String engineId,
                               MutableDirectBuffer buffer, int offset) {
        if (venueId == null || venueId.isBlank()) {
            throw new IllegalArgumentException("venueId is required");
        }
        if (sourceSessionId <= 0 || sourcePublicationEpoch <= 0 || seq <= 0) {
            throw new IllegalArgumentException("session/epoch/seq must be > 0");
        }
        MarketDataV2Encoder encoder = new MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderEncoder())
            .instrumentId(m.instrumentId())
            .timestamp(m.timestampNanos())
            .lastPrice(m.lastPrice())
            .volume(m.volume())
            .openInterest(m.openInterest())
            .synthetic((short) (m.synthetic() ? 1 : 0))
            .counterpartyId(venueId)
            .exchange(exchange == null ? "" : exchange)
            .sourceSessionId(sourceSessionId)
            .sourcePublicationEpoch(sourcePublicationEpoch)
            .seq(seq)
            .publishTime(publishTime)
            .environment(environment)
            .replayEpoch(Math.max(0, replayEpoch))
            .replaySessionId(replaySessionId == null ? "" : replaySessionId)
            .recordingId(Math.max(0, recordingId))
            .framePosition(Math.max(0, framePosition))
            .engineId(engineId == null ? "" : engineId);
        MarketDataV2Encoder.BidsEncoder bids = encoder.bidsCount(DEPTH);
        for (int i = 0; i < DEPTH; i++) {
            bids.next().price(price(m.bidPrices(), i)).qty(qty(m.bidQtys(), i));
        }
        MarketDataV2Encoder.AsksEncoder asks = encoder.asksCount(DEPTH);
        for (int i = 0; i < DEPTH; i++) {
            asks.next().price(price(m.askPrices(), i)).qty(qty(m.askQtys(), i));
        }
        return encoder.encodedLength() + MessageHeaderEncoder.ENCODED_LENGTH;
    }

    public static MarketDataMessage decode(DirectBuffer buffer, int offset, int length) {
        MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
        if (header.templateId() == MarketDataV2Encoder.TEMPLATE_ID) {
            return decodeV2(buffer, offset);
        }
        if (header.templateId() != MarketDataEncoder.TEMPLATE_ID) {
            throw new IllegalArgumentException("unknown market data template: " + header.templateId());
        }
        MarketDataDecoder decoder = new MarketDataDecoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());

        double[] bidPrices = new double[DEPTH];
        int[] bidQtys = new int[DEPTH];
        double[] askPrices = new double[DEPTH];
        int[] askQtys = new int[DEPTH];

        int i = 0;
        for (MarketDataDecoder.BidsDecoder bid : decoder.bids()) {
            if (i >= DEPTH) {
                break;
            }
            bidPrices[i] = bid.price();
            bidQtys[i] = bid.qty();
            i++;
        }
        i = 0;
        for (MarketDataDecoder.AsksDecoder ask : decoder.asks()) {
            if (i >= DEPTH) {
                break;
            }
            askPrices[i] = ask.price();
            askQtys[i] = ask.qty();
            i++;
        }

        return new MarketDataMessage(
            decoder.instrumentId(),
            decoder.timestamp(),
            decoder.lastPrice(),
            decoder.volume(),
            decoder.openInterest(),
            bidPrices,
            bidQtys,
            askPrices,
            askQtys,
            decoder.synthetic() != 0
        );
    }

    /**
     * Decode a MarketDataV2 frame without discarding venue/session/sequence
     * context. This is the runtime-side canonical decode path.
     */
    public static MarketDataEnvelope decodeEnvelope(DirectBuffer buffer, int offset) {
        MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
        if (header.templateId() != MarketDataV2Encoder.TEMPLATE_ID) {
            throw new IllegalArgumentException("venue envelope requires MarketDataV2, template="
                + header.templateId());
        }
        MarketDataV2Decoder decoder = new MarketDataV2Decoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        VenueEnvelopeValidator.requireMarketDataV2(decoder);

        double[] bidPrices = new double[DEPTH];
        int[] bidQtys = new int[DEPTH];
        double[] askPrices = new double[DEPTH];
        int[] askQtys = new int[DEPTH];
        int i = 0;
        for (MarketDataV2Decoder.BidsDecoder bid : decoder.bids()) {
            if (i >= DEPTH) break;
            bidPrices[i] = bid.price();
            bidQtys[i] = bid.qty();
            i++;
        }
        i = 0;
        for (MarketDataV2Decoder.AsksDecoder ask : decoder.asks()) {
            if (i >= DEPTH) break;
            askPrices[i] = ask.price();
            askQtys[i] = ask.qty();
            i++;
        }
        return new MarketDataEnvelope(
            decoder.counterpartyId(),
            decoder.exchange(),
            decoder.instrumentId(),
            decoder.sourceSessionId(),
            decoder.sourcePublicationEpoch(),
            decoder.seq(),
            decoder.timestamp(),
            decoder.publishTime(),
            decoder.environment(),
            decoder.replayEpoch(),
            decoder.replaySessionId(),
            decoder.recordingId(),
            decoder.framePosition(),
            decoder.engineId(),
            decoder.synthetic() != 0,
            decoder.lastPrice(),
            decoder.volume(),
            decoder.openInterest(),
            bidPrices,
            bidQtys,
            askPrices,
            askQtys);
    }

    public static MarketDataMessage decodeV2(DirectBuffer buffer, int offset) {
        return decodeEnvelope(buffer, offset).toLegacy();
    }

    private static double price(double[] values, int i) {
        return i < values.length ? values[i] : 0.0;
    }

    private static int qty(int[] values, int i) {
        return i < values.length ? values[i] : 0;
    }
}
