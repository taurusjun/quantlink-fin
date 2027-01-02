package com.quantlink.fin.aeron;

import com.quantlink.fin.sbe.AccountSnapshotDecoder;
import com.quantlink.fin.sbe.AccountSnapshotEncoder;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import com.quantlink.fin.sbe.OrderRequestV2Decoder;
import com.quantlink.fin.sbe.OrderRequestV2Encoder;
import com.quantlink.fin.sbe.OrderUpdateV2Decoder;
import com.quantlink.fin.sbe.OrderUpdateV2Encoder;
import com.quantlink.fin.sbe.OrderStatus;
import com.quantlink.fin.sbe.PositionSnapshotV2Decoder;
import com.quantlink.fin.sbe.PositionSnapshotV2Encoder;
import com.quantlink.fin.sbe.Side;
import com.quantlink.fin.sbe.TimeInForce;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static com.quantlink.fin.aeron.VenueContractGuards.SequenceDecision.ACCEPT;
import static com.quantlink.fin.aeron.VenueContractGuards.SequenceDecision.DUPLICATE_OR_STALE;
import static com.quantlink.fin.aeron.VenueContractGuards.SequenceDecision.GAP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VenueContractConformanceTest {
    @Test
    void v01Identity() {
        VenueContractGuards.requireIdentity("SIMNOW", "SIMNOW", "SIMNOW");
        assertThrows(IllegalArgumentException.class,
            () -> VenueContractGuards.requireIdentity("SIMNOW", "SIMGUOSHENG", "SIMNOW"));
    }

    @Test
    void v02MarketDataFields() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        var encoder = new com.quantlink.fin.sbe.MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612")
            .timestamp(1)
            .lastPrice(918.42)
            .volume(1)
            .openInterest(2)
            .synthetic((short) 0)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .seq(1)
            .publishTime(1)
            .environment("SHADOW")
            .replayEpoch(0)
            .replaySessionId("")
            .recordingId(0)
            .framePosition(0)
            .engineId("");
        encoder.bidsCount(1).next().price(918.40).qty(1);
        encoder.asksCount(1).next().price(918.44).qty(1);
        var decoder = new com.quantlink.fin.sbe.MarketDataV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        VenueEnvelopeValidator.requireMarketDataV2(decoder);
        assertEquals("SIMNOW", decoder.counterpartyId());
        assertEquals(1, decoder.bids().count());
    }

    @Test
    void v03SequenceDuplicateAndGap() {
        var tracker = new VenueContractGuards.SequenceTracker();
        var key = new VenueContractGuards.SeqKey("SIMNOW", 77, 3, "SHFE", "au2612");
        assertEquals(ACCEPT, tracker.observe(key, 1));
        assertEquals(ACCEPT, tracker.observe(key, 2));
        assertEquals(DUPLICATE_OR_STALE, tracker.observe(key, 2));
        assertEquals(GAP, tracker.observe(key, 4));
        assertEquals(4, tracker.last(key));
    }

    @Test
    void v04SessionEpochSwitch() {
        var guard = new VenueContractGuards.EpochGuard();
        assertTrue(guard.accept(77, 1));
        assertTrue(guard.accept(77, 2));
        assertFalse(guard.accept(77, 1));
        assertTrue(guard.accept(78, 1));
        assertEquals(78, guard.session());
    }

    @Test
    void v05OrderIdempotency() {
        var deduper = new VenueContractGuards.OrderDeduper();
        assertTrue(deduper.firstSeen("req-1"));
        assertFalse(deduper.firstSeen("req-1"));
        assertThrows(IllegalArgumentException.class, () -> deduper.firstSeen(""));
    }

    @Test
    void v06CancelFencing() {
        var guard = new VenueContractGuards.FencingGuard(1001, 9);
        guard.require(1001, 9);
        assertThrows(IllegalStateException.class, () -> guard.require(1000, 9));
        assertThrows(IllegalStateException.class, () -> guard.require(1001, 8));
    }

    @Test
    void v07OrderUpdateAndTradeFields() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        new OrderUpdateV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .clientOrderId(1)
            .exchangeOrderId("CFFEX200000001")
            .status(OrderStatus.ACK)
            .filledQty(0)
            .remainingQty(1)
            .avgPrice(0)
            .reason("")
            .timestamp(1)
            .requestId("req-1")
            .strategyKey("s")
            .sequence(1)
            .accountId("TEST-001")
            .bookId("b")
            .deploymentId(1)
            .deploymentGeneration(1)
            .counterpartyId("SIMNOW")
            .exchange("SHFE")
            .routeId("ors-simnow-test-001")
            .orderEpoch(9)
            .fencingToken(1001)
            .environment("SHADOW")
            .sourceSessionId(77)
            .sourcePublicationEpoch(3)
            .eventTime(1);
        var update = new OrderUpdateV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals("CFFEX200000001", update.exchangeOrderId());
        assertEquals(77, update.sourceSessionId());
    }

    @Test
    void v08AccountAndPosition() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        new AccountSnapshotEncoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .accountId("TEST-001")
            .balance(1).available(1).margin(0).frozenMargin(0)
            .commission(0).closeProfit(0).positionProfit(0).timestamp(1)
            .deposit(0).withdraw(0)
            .counterpartyId("SIMNOW").environment("SHADOW")
            .snapshotId("s1").tradingDay("20261112").staleAfterMs(5000);
        var account = new AccountSnapshotDecoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        assertEquals("SIMNOW", account.counterpartyId());

        UnsafeBuffer posBuffer = new UnsafeBuffer(new byte[2048]);
        new PositionSnapshotV2Encoder()
            .wrapAndApplyHeader(posBuffer, 0, new MessageHeaderEncoder())
            .accountId("TEST-001").instrumentId("au2612")
            .longQty(1).shortQty(0).todayLong(1).todayShort(0)
            .yesterdayLong(0).yesterdayShort(0).avgPrice(1).timestamp(1)
            .longAvgPrice(1).shortAvgPrice(0).exchange("SHFE")
            .counterpartyId("SIMNOW").deploymentId(1).deploymentGeneration(1)
            .orderEpoch(9).fencingToken(1001).settlementPrice(1)
            .environment("SHADOW").snapshotId("p1")
            .source(com.quantlink.fin.sbe.DataSource.CTP);
        var position = new PositionSnapshotV2Decoder()
            .wrapAndApplyHeader(posBuffer, 0, new MessageHeaderDecoder());
        assertEquals(com.quantlink.fin.sbe.DataSource.CTP, position.source());
    }

    @Test
    void v09SnapshotStale() {
        assertFalse(VenueContractGuards.stale(1000, 1500, 1000));
        assertTrue(VenueContractGuards.stale(1000, 2500, 1000));
        assertTrue(VenueContractGuards.stale(0, 2500, 1000));
    }

    @Test
    void v10UnknownCapabilityFailsClosed() {
        var caps = new VenueContractGuards.Capabilities(
            Map.of("SIMNOW", Set.of("MD", "ORDER")));
        caps.require("SIMNOW", "MD");
        assertThrows(IllegalArgumentException.class, () -> caps.require("SIMNOW", "REPLAY"));
        assertThrows(IllegalArgumentException.class, () -> caps.require("UNKNOWN", "MD"));
    }

    @Test
    void v11SharedStreamScopedByVenue() {
        var keys = new VenueContractGuards.VenueScopedKeys();
        assertTrue(keys.firstSeen("aeron:ipc", 1001, "SIMVENUE"));
        assertTrue(keys.firstSeen("aeron:ipc", 1001, "SIMNOW"));
        assertFalse(keys.firstSeen("aeron:ipc", 1001, "SIMVENUE"));
    }

    @Test
    void v12ReplayContext() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[2048]);
        new com.quantlink.fin.sbe.MarketDataV2Encoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
            .instrumentId("au2612").timestamp(1).lastPrice(1).volume(1)
            .openInterest(1).synthetic((short) 0).counterpartyId("SIMNOW")
            .exchange("SHFE").sourceSessionId(77).sourcePublicationEpoch(3)
            .seq(1).publishTime(1).environment("REPLAY").replayEpoch(5)
            .replaySessionId("rs-1").recordingId(1021).framePosition(1)
            .engineId("eng-1").bidsCount(0);
        var decoder = new com.quantlink.fin.sbe.MarketDataV2Decoder()
            .wrapAndApplyHeader(buffer, 0, new MessageHeaderDecoder());
        VenueEnvelopeValidator.requireMarketDataV2(decoder);
        assertEquals("rs-1", decoder.replaySessionId());
    }
}
