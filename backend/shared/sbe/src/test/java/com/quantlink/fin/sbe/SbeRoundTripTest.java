package com.quantlink.fin.sbe;

import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SbeRoundTripTest {
    private static final int BUF_SIZE = 4096;

    private static UnsafeBuffer buffer() {
        return new UnsafeBuffer(new byte[BUF_SIZE]);
    }

    @Test
    void instrumentFutureAndOptionRoundTrip() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();

        new InstrumentEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .instrumentId("au2612")
            .exchange("SHFE")
            .instrumentType(InstrumentType.FUTURE)
            .product("au")
            .underlyingId("au2612")
            .expiry(202612)
            .strike(0.0)
            .callPut(CallPut.CALL)
            .multiplier(1000)
            .tickSize(0.02)
            .lotSize(1);

        InstrumentDecoder decoder = new InstrumentDecoder()
            .wrapAndApplyHeader(buf, 0, new MessageHeaderDecoder());

        assertEquals("au2612", decoder.instrumentId());
        assertEquals("SHFE", decoder.exchange());
        assertEquals(InstrumentType.FUTURE, decoder.instrumentType());
        assertEquals("au", decoder.product());
        assertEquals(202612, decoder.expiry());
        assertEquals(1000, decoder.multiplier());
        assertEquals(0.02, decoder.tickSize(), 1e-9);
        assertEquals(1, decoder.lotSize());

        UnsafeBuffer optBuf = buffer();
        new InstrumentEncoder()
            .wrapAndApplyHeader(optBuf, 0, header)
            .instrumentId("au2612C920")
            .exchange("SHFE")
            .instrumentType(InstrumentType.OPTION)
            .product("au")
            .underlyingId("au2612")
            .expiry(202612)
            .strike(920.0)
            .callPut(CallPut.CALL)
            .multiplier(1000)
            .tickSize(0.02)
            .lotSize(1);

        InstrumentDecoder opt = new InstrumentDecoder()
            .wrapAndApplyHeader(optBuf, 0, new MessageHeaderDecoder());
        assertEquals(InstrumentType.OPTION, opt.instrumentType());
        assertEquals("au2612", opt.underlyingId());
        assertEquals(920.0, opt.strike(), 1e-9);
        assertEquals(CallPut.CALL, opt.callPut());
    }

    @Test
    void marketDataRoundTripWithDepth() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();

        MarketDataEncoder encoder = new MarketDataEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .instrumentId("au2612")
            .timestamp(1_760_000_000_000_000_000L)
            .lastPrice(918.42)
            .volume(12345)
            .openInterest(6789.0)
            .synthetic((short) 0)
            .counterpartyId("SIMVENUE")
            .exchange("SHFE");

        MarketDataEncoder.BidsEncoder bids = encoder.bidsCount(2);
        bids.next().price(918.40).qty(5);
        bids.next().price(918.38).qty(7);

        MarketDataEncoder.AsksEncoder asks = encoder.asksCount(2);
        asks.next().price(918.44).qty(4);
        asks.next().price(918.46).qty(9);

        MarketDataDecoder decoder = new MarketDataDecoder()
            .wrapAndApplyHeader(buf, 0, new MessageHeaderDecoder());

        assertEquals("au2612", decoder.instrumentId());
        assertEquals(918.42, decoder.lastPrice(), 1e-9);
        assertEquals(12345, decoder.volume());
        assertEquals(0, decoder.synthetic());
        assertEquals("SIMVENUE", decoder.counterpartyId());
        assertEquals("SHFE", decoder.exchange());

        int bidCount = 0;
        for (MarketDataDecoder.BidsDecoder bid : decoder.bids()) {
            assertEquals(918.40 - bidCount * 0.02, bid.price(), 1e-9);
            bidCount++;
        }
        assertEquals(2, bidCount);

        int askCount = 0;
        for (MarketDataDecoder.AsksDecoder ask : decoder.asks()) {
            assertEquals(918.44 + askCount * 0.02, ask.price(), 1e-9);
            askCount++;
        }
        assertEquals(2, askCount);
    }

    @Test
    void orderRequestRoundTrip() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();

        new OrderRequestEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .clientOrderId(900_000_001L)
            .instrumentId("au2612C920")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(15.82)
            .qty(2)
            .accountId("TEST-001")
            .strategyId(1)
            .timestamp(1_760_000_000_000_000_000L)
            .requestId("req-123456")
            .strategyKey("TEST-STRAT-PAIR-01")
            .bookId("11111111-1111-1111-1111-111111111111")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(7L)
            .deploymentGeneration(3L)
            .orderEpoch(9L)
            .environment("SHADOW");

        OrderRequestDecoder decoder = new OrderRequestDecoder()
            .wrapAndApplyHeader(buf, 0, new MessageHeaderDecoder());
        assertEquals(900_000_001L, decoder.clientOrderId());
        assertEquals("au2612C920", decoder.instrumentId());
        assertEquals(Side.BUY, decoder.side());
        assertEquals(Offset.OPEN, decoder.offsetFlag());
        assertEquals(OrderType.LIMIT, decoder.orderType());
        assertEquals(TimeInForce.DAY, decoder.timeInForce());
        assertEquals(15.82, decoder.price(), 1e-9);
        assertEquals(2, decoder.qty());
        assertEquals("TEST-001", decoder.accountId());
        assertEquals("req-123456", decoder.requestId());
        assertEquals("TEST-STRAT-PAIR-01", decoder.strategyKey());
        assertEquals("11111111-1111-1111-1111-111111111111", decoder.bookId());
        assertEquals("SIMVENUE", decoder.counterpartyId());
        assertEquals("SHFE", decoder.exchange());
        assertEquals(7L, decoder.deploymentId());
        assertEquals(3L, decoder.deploymentGeneration());
        assertEquals(9L, decoder.orderEpoch());
        assertEquals("SHADOW", decoder.environment());
    }

    @Test
    void orderUpdateAndTradeRoundTrip() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();

        new OrderUpdateEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .clientOrderId(900_000_001L)
            .exchangeOrderId("CFFEX200000001")
            .status(OrderStatus.FILLED)
            .filledQty(2)
            .remainingQty(0)
            .avgPrice(15.82)
            .reason("")
            .timestamp(1_760_000_000_000_000_000L)
            .requestId("req-update")
            .strategyKey("TEST-STRAT-PAIR-01")
            .sequence(42L)
            .accountId("SIMVENUE-001")
            .bookId("11111111-1111-1111-1111-111111111111")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(7L)
            .deploymentGeneration(3L)
            .orderEpoch(9L)
            .environment("SHADOW");

        OrderUpdateDecoder update = new OrderUpdateDecoder()
            .wrapAndApplyHeader(buf, 0, new MessageHeaderDecoder());
        assertEquals(OrderStatus.FILLED, update.status());
        assertEquals(2, update.filledQty());
        assertEquals("CFFEX200000001", update.exchangeOrderId());
        assertEquals("req-update", update.requestId());
        assertEquals("TEST-STRAT-PAIR-01", update.strategyKey());
        assertEquals(42L, update.sequence());
        assertEquals("SIMVENUE-001", update.accountId());
        assertEquals("11111111-1111-1111-1111-111111111111", update.bookId());
        assertEquals("SHFE", update.exchange());
        assertEquals(7L, update.deploymentId());
        assertEquals("SHADOW", update.environment());

        UnsafeBuffer tradeBuf = buffer();
        new TradeEncoder()
            .wrapAndApplyHeader(tradeBuf, 0, header)
            .tradeId("TR0001")
            .clientOrderId(900_000_001L)
            .instrumentId("au2612C920")
            .side(Side.BUY)
            .price(15.82)
            .qty(2)
            .timestamp(1_760_000_000_000_000_000L)
            .requestId("req-trade")
            .strategyKey("TEST-STRAT-PAIR-01")
            .accountId("SIMVENUE-001")
            .bookId("11111111-1111-1111-1111-111111111111")
            .counterpartyId("SIMVENUE")
            .exchange("SHFE")
            .deploymentId(7L)
            .deploymentGeneration(3L)
            .orderEpoch(9L)
            .environment("SHADOW");

        TradeDecoder trade = new TradeDecoder()
            .wrapAndApplyHeader(tradeBuf, 0, new MessageHeaderDecoder());
        assertEquals("TR0001", trade.tradeId());
        assertEquals(15.82, trade.price(), 1e-9);
        assertEquals(2, trade.qty());
        assertEquals("req-trade", trade.requestId());
        assertEquals("TEST-STRAT-PAIR-01", trade.strategyKey());
        assertEquals("SIMVENUE-001", trade.accountId());
        assertEquals("11111111-1111-1111-1111-111111111111", trade.bookId());
        assertEquals("SHFE", trade.exchange());
        assertEquals(7L, trade.deploymentId());
        assertEquals("SHADOW", trade.environment());
    }

    @Test
    void accountPositionHealthRoundTrip() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();

        new AccountSnapshotEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .accountId("TEST-001")
            .balance(1_000_000.0)
            .available(800_000.0)
            .margin(200_000.0)
            .frozenMargin(0.0)
            .commission(150.0)
            .closeProfit(500.0)
            .positionProfit(-200.0)
            .timestamp(1_760_000_000_000_000_000L);

        AccountSnapshotDecoder account = new AccountSnapshotDecoder()
            .wrapAndApplyHeader(buf, 0, new MessageHeaderDecoder());
        assertEquals("TEST-001", account.accountId());
        assertEquals(1_000_000.0, account.balance(), 1e-9);
        assertEquals(800_000.0, account.available(), 1e-9);

        UnsafeBuffer posBuf = buffer();
        new PositionSnapshotEncoder()
            .wrapAndApplyHeader(posBuf, 0, header)
            .accountId("TEST-001")
            .instrumentId("au2612")
            .longQty(2)
            .shortQty(0)
            .todayLong(1)
            .todayShort(0)
            .yesterdayLong(1)
            .yesterdayShort(0)
            .avgPrice(918.42)
            .timestamp(1_760_000_000_000_000_000L)
            .longAvgPrice(918.40)
            .shortAvgPrice(918.44);

        PositionSnapshotDecoder position = new PositionSnapshotDecoder()
            .wrapAndApplyHeader(posBuf, 0, new MessageHeaderDecoder());
        assertEquals("au2612", position.instrumentId());
        assertEquals(2, position.longQty());
        assertEquals(1, position.todayLong());
        assertEquals(918.42, position.avgPrice(), 1e-9);
        assertEquals(918.40, position.longAvgPrice(), 1e-9);
        assertEquals(918.44, position.shortAvgPrice(), 1e-9);

        UnsafeBuffer healthBuf = buffer();
        new GatewayHealthEncoder()
            .wrapAndApplyHeader(healthBuf, 0, header)
            .gatewayId("ors-ctp-1")
            .state(GatewayState.UP)
            .lastTickAgeMs(12)
            .queueDepth(3)
            .message("ok")
            .timestamp(1_760_000_000_000_000_000L);

        GatewayHealthDecoder health = new GatewayHealthDecoder()
            .wrapAndApplyHeader(healthBuf, 0, new MessageHeaderDecoder());
        assertEquals(GatewayState.UP, health.state());
        assertEquals(12, health.lastTickAgeMs());
        assertEquals("ok", health.message());
    }

    @Test
    void writeGoldenFixturesForCppInterop() throws Exception {
        Path dir = Path.of("build", "sbe-golden");
        Files.createDirectories(dir);

        UnsafeBuffer instrumentBuf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();
        new InstrumentEncoder()
            .wrapAndApplyHeader(instrumentBuf, 0, header)
            .instrumentId("au2612C920")
            .exchange("SHFE")
            .instrumentType(InstrumentType.OPTION)
            .product("au")
            .underlyingId("au2612")
            .expiry(202612)
            .strike(920.0)
            .callPut(CallPut.CALL)
            .multiplier(1000)
            .tickSize(0.02)
            .lotSize(1);
        Files.write(dir.resolve("instrument.bin"), instrumentBuf.byteArray());

        UnsafeBuffer orderBuf = buffer();
        new OrderRequestEncoder()
            .wrapAndApplyHeader(orderBuf, 0, header)
            .clientOrderId(900_000_001L)
            .instrumentId("au2612C920")
            .side(Side.BUY)
            .offsetFlag(Offset.OPEN)
            .orderType(OrderType.LIMIT)
            .timeInForce(TimeInForce.DAY)
            .price(15.82)
            .qty(2)
            .accountId("TEST-001")
            .strategyId(1)
            .timestamp(1_760_000_000_000_000_000L);
        Files.write(dir.resolve("order.bin"), orderBuf.byteArray());

        UnsafeBuffer mdV2Buf = buffer();
        new MarketDataV2Encoder()
            .wrapAndApplyHeader(mdV2Buf, 0, header)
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
        Files.write(dir.resolve("marketdata_v2.bin"), mdV2Buf.byteArray());

        UnsafeBuffer sessionBuf = buffer();
        VenueSessionEncoder session = new VenueSessionEncoder()
            .wrapAndApplyHeader(sessionBuf, 0, header)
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
        VenueSessionEncoder.LastSeqByStreamEncoder seqGroup = session.lastSeqByStreamCount(2);
        seqGroup.next().streamId(1100).lastSeq(100);
        seqGroup.next().streamId(2102).lastSeq(7);
        Files.write(dir.resolve("venue_session.bin"), sessionBuf.byteArray());
    }

    @Test
    void headerContainsExpectedTemplateAndVersion() {
        UnsafeBuffer buf = buffer();
        MessageHeaderEncoder header = new MessageHeaderEncoder();
        new InstrumentEncoder()
            .wrapAndApplyHeader(buf, 0, header)
            .instrumentId("au2612")
            .exchange("SHFE")
            .instrumentType(InstrumentType.FUTURE)
            .product("au")
            .underlyingId("au2612")
            .expiry(202612)
            .strike(0.0)
            .callPut(CallPut.CALL)
            .multiplier(1000)
            .tickSize(0.02)
            .lotSize(1);

        MessageHeaderDecoder decoded = new MessageHeaderDecoder().wrap(buf, 0);
        assertEquals(InstrumentEncoder.TEMPLATE_ID, decoded.templateId());
        assertEquals(InstrumentEncoder.SCHEMA_ID, decoded.schemaId());
        assertEquals(InstrumentEncoder.SCHEMA_VERSION, decoded.version());
        assertTrue(decoded.blockLength() > 0);
    }
}
