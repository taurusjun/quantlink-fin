package com.quantlink.fin.indicator.slice;

import com.quantlink.fin.sbe.MarketDataDecoder;
import com.quantlink.fin.sbe.MarketDataV2Decoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import org.agrona.DirectBuffer;

/**
 * Decodes the recorded 1001 MarketData SBE payload into the slice's
 * MarketEvent. The recording's counterparty/exchange fields may be blank on
 * older messages, so explicit defaults are required for the POC.
 */
public final class SbeMarketEventDecoder implements AeronArchiveAdapter.EventDecoder {
    private final String defaultCounterparty;
    private final String defaultExchange;

    public SbeMarketEventDecoder(String defaultCounterparty, String defaultExchange) {
        this.defaultCounterparty = defaultCounterparty;
        this.defaultExchange = defaultExchange;
    }

    @Override
    public MarketEvent decode(DirectBuffer buffer, int offset, int length,
                              long frameStart, int frameLength, int sessionId) {
        try {
            MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
            if (header.templateId() == MarketDataV2Decoder.TEMPLATE_ID) {
                MarketDataV2Decoder d = new MarketDataV2Decoder()
                    .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                String instrument = d.instrumentId();
                if (instrument.isBlank()) return null;
                String counterparty = d.counterpartyId();
                if (counterparty.isBlank()) counterparty = defaultCounterparty;
                String exchange = d.exchange();
                if (exchange.isBlank()) exchange = defaultExchange;
                if (counterparty.isBlank() || exchange.isBlank()) return null;
                double price = d.lastPrice();
                if (!(price > 0) || !Double.isFinite(price)) return null;
                long eventMillis = d.timestamp();
                if (eventMillis > 10_000_000_000L) eventMillis /= 1_000_000L;
                return new MarketEvent(counterparty, exchange, instrument,
                    sessionId, d.seq(), frameStart, Math.max(1, frameLength),
                    eventMillis, price);
            }
            MarketDataDecoder d = new MarketDataDecoder()
                .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
            String instrument = d.instrumentId();
            if (instrument.isBlank()) return null;
            String counterparty = d.counterpartyId();
            if (counterparty.isBlank()) counterparty = defaultCounterparty;
            String exchange = d.exchange();
            if (exchange.isBlank()) exchange = defaultExchange;
            if (counterparty.isBlank() || exchange.isBlank()) return null;

            double price = d.lastPrice();
            if (!(price > 0) || !Double.isFinite(price)) price = mid(d);
            if (!(price > 0) || !Double.isFinite(price)) return null;

            long eventMillis = d.timestamp();
            if (eventMillis > 10_000_000_000L) eventMillis /= 1_000_000L;

            return new MarketEvent(
                counterparty, exchange, instrument, sessionId,
                Math.max(1L, frameStart), frameStart, Math.max(1, frameLength),
                eventMillis, price);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static double mid(MarketDataDecoder d) {
        double bid = 0;
        for (MarketDataDecoder.BidsDecoder b : d.bids()) {
            if (b.price() > 0) { bid = b.price(); break; }
        }
        double ask = 0;
        for (MarketDataDecoder.AsksDecoder a : d.asks()) {
            if (a.price() > 0) { ask = a.price(); break; }
        }
        return bid > 0 && ask > 0 ? (bid + ask) / 2.0 : 0;
    }
}
