package com.quantlink.fin.sbe;

import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SbeV2RoundTripTest {
    @Test
    void orderRequestV2RoundTripKeepsContext() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
        new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(42)
            .instrumentId("ag2612")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(11800)
            .qty(2)
            .accountId("SIMVENUE-001")
            .strategyId(0)
            .timestamp(1_760_000_000_000_000_000L)
            .targetAgentId("agent-simvenue-01")
            .routeId("ors-simvenue-001")
            .fencingToken(7)
            .requestId("req-v2")
            .strategyKey("PAIR-SIMVENUE-MW9C01BR")
            .bookId("book-1")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(25)
            .deploymentGeneration(3)
            .orderEpoch(9)
            .environment("SHADOW");

        OrderRequestV2Decoder decoder = new OrderRequestV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(OrderRequestV2Encoder.TEMPLATE_ID, decoder.sbeTemplateId());
        assertEquals(42, decoder.clientOrderId());
        assertEquals("ag2612", decoder.instrumentId());
        assertEquals(7, decoder.fencingToken());
        assertEquals(25, decoder.deploymentId());
        assertEquals(3, decoder.deploymentGeneration());
        assertEquals(9, decoder.orderEpoch());
    }

    @Test
    void v1OrderRequestRemainsReadable() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[1024]);
        new OrderRequestEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(43)
            .instrumentId("au2612")
            .side(Side.SELL)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(874)
            .qty(1)
            .accountId("SIMVENUE-001")
            .strategyId(0)
            .timestamp(1)
            .targetAgentId("agent-simvenue-01")
            .routeId("ors-simvenue-001")
            .fencingToken(7)
            .requestId("req-v1")
            .strategyKey("PAIR-SIMVENUE-MW9C01BR")
            .bookId("book-1")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(25)
            .deploymentGeneration(3)
            .orderEpoch(9)
            .environment("SHADOW");

        OrderRequestDecoder decoder = new OrderRequestDecoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(OrderRequestEncoder.TEMPLATE_ID, decoder.sbeTemplateId());
        assertEquals(43, decoder.clientOrderId());
        assertEquals("au2612", decoder.instrumentId());
    }

    @Test
    void marketDataV2RoundTripKeepsVenueAndReplayContext() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        new MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .timestamp(1_760_000_000_000_000_000L)
            .lastPrice(918.42)
            .volume(12345)
            .openInterest(6789.0)
            .synthetic((short) 0)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .seq(42)
            .publishTime(1_760_000_000_000_000_100L)
            .environment("SHADOW")
            .replayEpoch(5)
            .replaySessionId("replay-session-1")
            .recordingId(1021)
            .framePosition(33554319)
            .engineId("engine-au-1")
            .bidsCount(1).next().price(918.40).qty(5);

        MarketDataV2Decoder decoder = new MarketDataV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(29, MarketDataV2Encoder.TEMPLATE_ID);
        assertEquals("SIMNOW", decoder.counterpartyId());
        assertEquals(77, decoder.sourceSessionId());
        assertEquals(3, decoder.sourcePublicationEpoch());
        assertEquals(42, decoder.seq());
        assertEquals("SHADOW", decoder.environment());
        assertEquals(5, decoder.replayEpoch());
        assertEquals("replay-session-1", decoder.replaySessionId());
        assertEquals(1021, decoder.recordingId());
        assertEquals(33554319, decoder.framePosition());
        assertEquals("engine-au-1", decoder.engineId());
        assertEquals(1, decoder.bids().count());
    }

    @Test
    void venueSessionRoundTripKeepsLeaseAndSeqGroup() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        VenueSessionEncoder encoder = new VenueSessionEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .counterpartyId("SIMNOW")
            .accountId("TEST-001")
            .orsId("ors-simnow-test-001")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .fencingToken(1001)
            .tradingDay("20261112")
            .loginState(GatewayState.UP)
            .settlementState(SettlementState.SETTLED)
            .leaseExpiry(1_760_000_100_000_000_000L)
            .adapterSessionId("ctp-session-77")
            .state(VenueSessionState.READY)
            .reason("")
            .timestamp(1_760_000_000_000_000_000L);
        VenueSessionEncoder.LastSeqByStreamEncoder seq = encoder.lastSeqByStreamCount(2);
        seq.next().streamId(1100).lastSeq(100);
        seq.next().streamId(2102).lastSeq(7);

        VenueSessionDecoder decoder = new VenueSessionDecoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(28, VenueSessionEncoder.TEMPLATE_ID);
        assertEquals("SIMNOW", decoder.counterpartyId());
        assertEquals("ors-simnow-test-001", decoder.orsId());
        assertEquals(VenueSessionState.READY, decoder.state());
        assertEquals(GatewayState.UP, decoder.loginState());
        assertEquals(SettlementState.SETTLED, decoder.settlementState());
        var seqGroup = decoder.lastSeqByStream();
        assertEquals(2, seqGroup.count());
        var it = seqGroup.iterator();
        var first = it.next();
        assertEquals(1100, first.streamId());
        assertEquals(100, first.lastSeq());
        var second = it.next();
        assertEquals(2102, second.streamId());
        assertEquals(7, second.lastSeq());
    }

    @Test
    void executionV2CarriesSessionFields() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[4096]);
        new OrderRequestV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(1)
            .instrumentId("au2612")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(918.42)
            .qty(1)
            .accountId("TEST-001")
            .strategyId(0)
            .timestamp(1)
            .targetAgentId("agent-simnow-01")
            .routeId("ors-simnow-test-001")
            .fencingToken(1001)
            .requestId("req-1")
            .strategyKey("strategy-1")
            .bookId("book-1")
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .deploymentId(1)
            .deploymentGeneration(1)
            .orderEpoch(1)
            .environment("SHADOW")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3);
        OrderRequestV2Decoder order = new OrderRequestV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals(77, order.sourceSessionId());
        assertEquals(3, order.sourcePublicationEpoch());

        UnsafeBuffer updateBuf = new UnsafeBuffer(new byte[4096]);
        new OrderUpdateV2Encoder()
            .wrapAndApplyHeader(updateBuf, 0, new MessageHeaderEncoder())
            .clientOrderId(1)
            .exchangeOrderId("CFFEX200000001")
            .status(OrderStatus.ACK)
            .filledQty(0)
            .remainingQty(1)
            .avgPrice(0)
            .reason("")
            .timestamp(1)
            .requestId("req-1")
            .strategyKey("strategy-1")
            .sequence(1)
            .accountId("TEST-001")
            .bookId("book-1")
            .deploymentId(1)
            .deploymentGeneration(1)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .routeId("ors-simnow-test-001")
            .orderEpoch(1)
            .fencingToken(1001)
            .environment("SHADOW")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .eventTime(1);
        OrderUpdateV2Decoder update = new OrderUpdateV2Decoder()
            .wrapAndApplyHeader(updateBuf, 0, new MessageHeaderDecoder());
        assertEquals(77, update.sourceSessionId());
        assertEquals(3, update.sourcePublicationEpoch());
        assertEquals(1, update.eventTime());
        assertEquals("CFFEX200000001", update.exchangeOrderId());

        UnsafeBuffer tradeBuf = new UnsafeBuffer(new byte[4096]);
        new TradeV2Encoder()
            .wrapAndApplyHeader(tradeBuf, 0, new MessageHeaderEncoder())
            .tradeId("T1")
            .clientOrderId(1)
            .instrumentId("au2612")
            .side(Side.BUY)
            .price(918.42)
            .qty(1)
            .timestamp(1)
            .requestId("req-1")
            .strategyKey("strategy-1")
            .accountId("TEST-001")
            .bookId("book-1")
            .deploymentId(1)
            .deploymentGeneration(1)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .routeId("ors-simnow-test-001")
            .orderEpoch(1)
            .fencingToken(1001)
            .environment("SHADOW")
            .fee(0.5)
            .sourceSessionId(77)
            .sourcePublicationEpoch(3);
        TradeV2Decoder trade = new TradeV2Decoder()
            .wrapAndApplyHeader(tradeBuf, 0, new MessageHeaderDecoder());
        assertEquals(0.5, trade.fee(), 1e-9);
        assertEquals(77, trade.sourceSessionId());
        assertEquals(3, trade.sourcePublicationEpoch());

        UnsafeBuffer cancelBuf = new UnsafeBuffer(new byte[4096]);
        new CancelRequestV2Encoder()
            .wrapAndApplyHeader(cancelBuf, 0, new MessageHeaderEncoder())
            .clientOrderId(1)
            .instrumentId("au2612")
            .accountId("TEST-001")
            .timestamp(1)
            .requestId("req-1")
            .fencingToken(1001)
            .routeId("ors-simnow-test-001")
            .orderEpoch(1)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .environment("SHADOW")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3);
        CancelRequestV2Decoder cancel = new CancelRequestV2Decoder()
            .wrapAndApplyHeader(cancelBuf, 0, new MessageHeaderDecoder());
        assertEquals("SIMNOW", cancel.counterpartyId());
        assertEquals("SHFE", cancel.exchange());
        assertEquals("SHADOW", cancel.environment());
        assertEquals(77, cancel.sourceSessionId());
        assertEquals(3, cancel.sourcePublicationEpoch());
    }

    @Test
    void accountAndPositionV2CarryUnifiedContext() {
        UnsafeBuffer accountBuf = new UnsafeBuffer(new byte[4096]);
        new AccountSnapshotEncoder()
            .wrapAndApplyHeader(accountBuf, 0, new MessageHeaderEncoder())
            .accountId("TEST-001")
            .balance(1)
            .available(1)
            .margin(0)
            .frozenMargin(0)
            .commission(0)
            .closeProfit(0)
            .positionProfit(0)
            .timestamp(1)
            .deposit(0)
            .withdraw(0)
            .counterpartyId("SIMNOW")
            .environment("SHADOW")
            .snapshotId("snap-1")
            .tradingDay("20261112")
            .staleAfterMs(5000);
        AccountSnapshotDecoder account = new AccountSnapshotDecoder()
            .wrapAndApplyHeader(accountBuf, 0, new MessageHeaderDecoder());
        assertEquals("SIMNOW", account.counterpartyId());
        assertEquals("SHADOW", account.environment());
        assertEquals("snap-1", account.snapshotId());
        assertEquals("20261112", account.tradingDay());
        assertEquals(5000, account.staleAfterMs());

        UnsafeBuffer posBuf = new UnsafeBuffer(new byte[4096]);
        new PositionSnapshotV2Encoder()
            .wrapAndApplyHeader(posBuf, 0, new MessageHeaderEncoder())
            .accountId("TEST-001")
            .instrumentId("au2612")
            .longQty(1)
            .shortQty(0)
            .todayLong(1)
            .todayShort(0)
            .yesterdayLong(0)
            .yesterdayShort(0)
            .avgPrice(918.42)
            .timestamp(1)
            .longAvgPrice(918.42)
            .shortAvgPrice(0)
            .exchange("SHFE")
            .counterpartyId("SIMNOW")
            .deploymentId(1)
            .deploymentGeneration(1)
            .orderEpoch(1)
            .fencingToken(1001)
            .settlementPrice(918.42)
            .environment("SHADOW")
            .snapshotId("pos-1")
            .source(DataSource.CTP);
        PositionSnapshotV2Decoder position = new PositionSnapshotV2Decoder()
            .wrapAndApplyHeader(posBuf, 0, new MessageHeaderDecoder());
        assertEquals("SHADOW", position.environment());
        assertEquals("pos-1", position.snapshotId());
        assertEquals(DataSource.CTP, position.source());
    }
}
