package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.OrderUpdateV2Encoder;
import com.quantlink.fin.sbe.TradeV2Decoder;
import com.quantlink.fin.sbe.TradeV2Encoder;
import org.agrona.DirectBuffer;

/** Decodes execution events into the venue-port envelopes. */
public final class VenueExecutionCodec {
    private VenueExecutionCodec() {
    }

    public static OrderUpdateEnvelope decodeOrderUpdate(DirectBuffer buffer, int offset) {
        MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
        if (header.templateId() != OrderUpdateV2Encoder.TEMPLATE_ID) {
            throw new IllegalArgumentException("expected OrderUpdateV2, template="
                + header.templateId());
        }
        OrderUpdateV2Decoder decoder = new OrderUpdateV2Decoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        return toOrderUpdateEnvelope(decoder);
    }

    public static OrderUpdateEnvelope toOrderUpdateEnvelope(OrderUpdateV2Decoder decoder) {
        return new OrderUpdateEnvelope(
            decoder.counterpartyId(),
            decoder.exchange(),
            decoder.accountId(),
            decoder.bookId(),
            decoder.routeId(),
            decoder.strategyKey(),
            decoder.environment(),
            decoder.clientOrderId(),
            decoder.exchangeOrderId(),
            decoder.status().name(),
            decoder.filledQty(),
            decoder.remainingQty(),
            decoder.avgPrice(),
            decoder.reason(),
            decoder.timestamp(),
            decoder.eventTime(),
            decoder.requestId(),
            decoder.sequence(),
            decoder.deploymentId(),
            decoder.deploymentGeneration(),
            decoder.orderEpoch(),
            decoder.fencingToken(),
            decoder.sourceSessionId(),
            decoder.sourcePublicationEpoch());
    }

    public static TradeEnvelope decodeTrade(DirectBuffer buffer, int offset) {
        MessageHeaderDecoder header = new MessageHeaderDecoder().wrap(buffer, offset);
        if (header.templateId() != TradeV2Encoder.TEMPLATE_ID) {
            throw new IllegalArgumentException("expected TradeV2, template="
                + header.templateId());
        }
        TradeV2Decoder decoder = new TradeV2Decoder()
            .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
        return toTradeEnvelope(decoder);
    }

    public static TradeEnvelope toTradeEnvelope(TradeV2Decoder decoder) {
        return new TradeEnvelope(
            decoder.counterpartyId(),
            decoder.exchange(),
            decoder.instrumentId(),
            decoder.accountId(),
            decoder.bookId(),
            decoder.routeId(),
            decoder.strategyKey(),
            decoder.environment(),
            decoder.tradeId(),
            decoder.clientOrderId(),
            decoder.side().name(),
            decoder.price(),
            decoder.qty(),
            decoder.fee(),
            decoder.timestamp(),
            decoder.requestId(),
            decoder.deploymentId(),
            decoder.deploymentGeneration(),
            decoder.orderEpoch(),
            decoder.fencingToken(),
            decoder.sourceSessionId(),
            decoder.sourcePublicationEpoch());
    }
}
