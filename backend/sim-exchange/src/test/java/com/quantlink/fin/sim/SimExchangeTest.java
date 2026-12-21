package com.quantlink.fin.sim;

import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.TradeV2Decoder;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimExchangeTest {
    private SimExchange exchange;

    @BeforeEach
    void setUp() {
        exchange = new SimExchange(1_000_000, 0.0);
        exchange.updateMarketData(new SimMarketData(
            "au2612",
            new double[]{100.0, 99.0, 98.0, 97.0, 96.0},
            new int[]{5, 10, 10, 10, 10},
            new double[]{101.0, 102.0, 103.0, 104.0, 105.0},
            new int[]{5, 10, 10, 10, 10}
        ));
    }

    @Test
    void limitBuyFillsAtBestAsk() {
        SimOrderUpdate update = exchange.submit(order(1L, SimSide.BUY, 101.0, 3, false, SimTimeInForce.DAY), 1L);
        assertEquals(SimOrderStatus.FILLED, update.status());
        assertEquals(3, update.filledQty());
        assertEquals(101.0, update.avgPrice(), 1e-9);
        assertEquals(3, exchange.position("au2612").netQty());
        assertEquals(1_000_000 - 303.0, exchange.account().cash(), 1e-9);
    }

    @Test
    void marketBuyWalksBook() {
        SimOrderUpdate update = exchange.submit(order(2L, SimSide.BUY, 0.0, 50, true, SimTimeInForce.FAK), 2L);
        assertEquals(SimOrderStatus.PARTIAL, update.status());
        assertEquals(45, update.filledQty());
        assertEquals(45, exchange.position("au2612").netQty());
        assertTrue(update.avgPrice() > 101.0);
        assertEquals(5, update.remainingQty());
    }

    @Test
    void fakCancelsUnfilledRemainder() {
        // consume first two ask levels, leaving 1 that cannot be filled
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{100}, new int[]{1}, new double[]{101, 102}, new int[]{1, 1}
        ));
        SimOrderUpdate update = exchange.submit(order(3L, SimSide.BUY, 102.0, 3, false, SimTimeInForce.FAK), 3L);
        assertEquals(SimOrderStatus.PARTIAL, update.status());
        assertEquals(2, update.filledQty());
        assertEquals(1, update.remainingQty());
    }

    @Test
    void dayOrderRestsAndCanBeCanceled() {
        SimOrderUpdate update = exchange.submit(order(4L, SimSide.BUY, 90.0, 2, false, SimTimeInForce.DAY), 4L);
        assertEquals(SimOrderStatus.OPEN, update.status());
        assertEquals(0, exchange.position("au2612").netQty());
        SimOrderUpdate cancel = exchange.cancel(4L);
        assertEquals(SimOrderStatus.CANCELED, cancel.status());
        assertEquals(2, cancel.remainingQty());
    }

    @Test
    void restingBuyFillsWhenMarketAskCrosses() {
        SimOrderUpdate resting = exchange.submit(
            order(7L, SimSide.BUY, 99.0, 2, false, SimTimeInForce.DAY), 7L);
        assertEquals(SimOrderStatus.OPEN, resting.status());
        assertEquals(0, exchange.position("au2612").netQty());

        var results = exchange.updateMarketData(new SimMarketData(
            "au2612",
            new double[]{98.0}, new int[]{5},
            new double[]{99.0}, new int[]{2}
        ));
        assertEquals(1, results.size());
        assertEquals(SimOrderStatus.FILLED, results.get(0).update().status());
        assertEquals(2, results.get(0).update().filledQty());
        assertEquals(2, exchange.position("au2612").netQty());
    }

    @Test
    void sellFillsAtBestBid() {
        SimOrderUpdate update = exchange.submit(order(5L, SimSide.SELL, 100.0, 4, false, SimTimeInForce.DAY), 5L);
        assertEquals(SimOrderStatus.FILLED, update.status());
        assertEquals(-4, exchange.position("au2612").netQty());
        assertEquals(1_000_000 + 400.0, exchange.account().cash(), 1e-9);
    }

    @Test
    void partialCancelPreservesFilledQty() {
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{100}, new int[]{1},
            new double[]{101}, new int[]{2}
        ));
        SimOrderUpdate partial = exchange.submit(
            order(8L, SimSide.BUY, 101.0, 5, false, SimTimeInForce.DAY), 8L);
        assertEquals(SimOrderStatus.PARTIAL, partial.status());
        assertEquals(2, partial.filledQty());

        SimOrderUpdate cancel = exchange.cancel(8L);
        assertEquals(SimOrderStatus.CANCELED, cancel.status());
        assertEquals(2, cancel.filledQty());
        assertEquals(3, cancel.remainingQty());
    }

    @Test
    void closeCannotReversePosition() {
        SimOrderUpdate rejected = exchange.submit(
            new SimOrderRequest(9L, "au2612", SimSide.SELL, 100.0, 1,
                false, SimTimeInForce.DAY, "", "", "SIMLOCAL-001", "CLOSE"), 9L);
        assertEquals(SimOrderStatus.REJECTED, rejected.status());
        assertEquals("CLOSE exceeds position", rejected.reason());
        assertEquals(0, exchange.position("au2612").netQty());
    }

    @Test
    void closeLongReturnsNotionalAndRealisesPnl() {
        exchange.submit(order(10L, SimSide.BUY, 101.0, 3, false, SimTimeInForce.DAY), 10L);
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{110.0}, new int[]{10},
            new double[]{111.0}, new int[]{10}
        ));

        SimOrderUpdate close = exchange.submit(new SimOrderRequest(
            11L, "au2612", SimSide.SELL, 110.0, 3, false, SimTimeInForce.DAY,
            "", "", "SIMLOCAL-001", "CLOSE"), 11L);

        assertEquals(SimOrderStatus.FILLED, close.status());
        assertEquals(0, exchange.position("au2612").netQty());
        assertEquals(27.0, exchange.account().realisedPnl(), 1e-9);
        assertEquals(1_000_027.0, exchange.account().cash(), 1e-9);
    }

    @Test
    void closeShortReturnsNotionalAndRealisesPnl() {
        exchange.submit(order(12L, SimSide.SELL, 100.0, 3, false, SimTimeInForce.DAY), 12L);
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{89.0}, new int[]{10},
            new double[]{90.0}, new int[]{10}
        ));

        SimOrderUpdate close = exchange.submit(new SimOrderRequest(
            13L, "au2612", SimSide.BUY, 90.0, 3, false, SimTimeInForce.DAY,
            "", "", "SIMLOCAL-001", "CLOSE"), 13L);

        assertEquals(SimOrderStatus.FILLED, close.status());
        assertEquals(0, exchange.position("au2612").netQty());
        assertEquals(30.0, exchange.account().realisedPnl(), 1e-9);
        assertEquals(1_000_030.0, exchange.account().cash(), 1e-9);
    }

    @Test
    void closeTodayOnlyClosesTodayBucket() {
        exchange.submit(order(16L, SimSide.BUY, 101.0, 2, false, SimTimeInForce.DAY), 16L);
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{110.0}, new int[]{10},
            new double[]{111.0}, new int[]{10}
        ));

        SimOrderUpdate close = exchange.submit(new SimOrderRequest(
            17L, "au2612", SimSide.SELL, 110.0, 2, false, SimTimeInForce.DAY,
            "", "", "SIMLOCAL-001", "CLOSE_TODAY"), 17L);

        assertEquals(SimOrderStatus.FILLED, close.status());
        var position = exchange.position("au2612");
        assertEquals(0, position.netQty());
        assertEquals(0, position.todayLong());
        assertEquals(0, position.yesterdayLong());
    }

    @Test
    void closeYesterdayOnlyClosesYesterdayBucket() {
        exchange.seedPosition("au2612", 2, 100.0, 0.0, 0, 0, 2, 0);
        exchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{110.0}, new int[]{10},
            new double[]{111.0}, new int[]{10}
        ));

        SimOrderUpdate close = exchange.submit(new SimOrderRequest(
            18L, "au2612", SimSide.SELL, 110.0, 2, false, SimTimeInForce.DAY,
            "", "", "SIMLOCAL-001", "CLOSE_YESTERDAY"), 18L);

        assertEquals(SimOrderStatus.FILLED, close.status());
        var position = exchange.position("au2612");
        assertEquals(0, position.netQty());
        assertEquals(0, position.todayLong());
        assertEquals(0, position.yesterdayLong());
    }

    @Test
    void closePaysItsOwnFee() {
        SimExchange feeExchange = new SimExchange(1_000_000, 0.0001);
        feeExchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{100.0}, new int[]{10},
            new double[]{101.0}, new int[]{10}
        ));
        feeExchange.submit(order(14L, SimSide.BUY, 101.0, 1, false, SimTimeInForce.DAY), 14L);
        feeExchange.updateMarketData(new SimMarketData(
            "au2612", new double[]{110.0}, new int[]{10},
            new double[]{111.0}, new int[]{10}
        ));
        feeExchange.submit(new SimOrderRequest(
            15L, "au2612", SimSide.SELL, 110.0, 1, false, SimTimeInForce.DAY,
            "", "", "SIMLOCAL-001", "CLOSE"), 15L);

        assertEquals(0.0211, feeExchange.account().fees(), 1e-9);
        assertEquals(1_000_008.9789, feeExchange.account().cash(), 1e-9);
    }

    @Test
    void multiLevelFillsHaveUniqueTradeIds() {
        UnsafeBuffer buffer = new UnsafeBuffer(new byte[512]);
        SimOrderCodec.encodeTrade(new SimFill(10L, "au2612", SimSide.BUY, 101.0, 1, 1L),
            buffer, 0);
        TradeV2Decoder first = new TradeV2Decoder().wrapAndApplyHeader(buffer, 0,
            new MessageHeaderDecoder());
        String firstId = first.tradeId();

        SimOrderCodec.encodeTrade(new SimFill(10L, "au2612", SimSide.BUY, 102.0, 1, 1L),
            buffer, 0);
        TradeV2Decoder second = new TradeV2Decoder().wrapAndApplyHeader(buffer, 0,
            new MessageHeaderDecoder());
        assertNotEquals(firstId, second.tradeId());
    }

    @Test
    void fokRejectsWhenNotFullyFillable() {
        SimOrderUpdate update = exchange.submit(order(6L, SimSide.BUY, 101.0, 6, false, SimTimeInForce.FOK), 6L);
        assertEquals(SimOrderStatus.CANCELED, update.status());
        assertEquals(0, exchange.position("au2612").netQty());
    }

    private static SimOrderRequest order(
        long id, SimSide side, double price, int qty, boolean market, SimTimeInForce tif
    ) {
        return new SimOrderRequest(id, "au2612", side, price, qty, market, tif);
    }

    // ------------------------------------------------------------------ CROSS rule (real quotes, size ignored)

    private static SimExchange crossExchange() {
        SimExchange cross = new SimExchange(1_000_000, 0.0, SimExchange.MatchRule.CROSS);
        cross.updateMarketData(new SimMarketData("ag2702C11000",
            new double[]{100.0}, new int[]{1}, new double[]{101.0}, new int[]{1}));
        return cross;
    }

    @Test
    void crossFillsTheWholeOrderAtItsOwnPriceWhateverTheSizeOnTheBook() {
        SimExchange cross = crossExchange();
        SimOrderUpdate update = cross.submit(new SimOrderRequest(21L, "ag2702C11000", SimSide.BUY, 102.0, 7,
            false, SimTimeInForce.FAK), 1L);
        assertEquals(SimOrderStatus.FILLED, update.status());
        assertEquals(7, update.filledQty());
        assertEquals(102.0, update.avgPrice(), 1e-9);
        assertEquals(7, cross.position("ag2702C11000").netQty());
        // the book is not used up: the next order crosses again
        SimOrderUpdate again = cross.submit(new SimOrderRequest(22L, "ag2702C11000", SimSide.SELL, 100.0, 3,
            false, SimTimeInForce.FAK), 2L);
        assertEquals(SimOrderStatus.FILLED, again.status());
        assertEquals(100.0, again.avgPrice(), 1e-9);
        assertEquals(4, cross.position("ag2702C11000").netQty());
    }

    @Test
    void crossCancelsAFakThatDoesNotReachTheOppositeBest() {
        SimExchange cross = crossExchange();
        SimOrderUpdate buy = cross.submit(new SimOrderRequest(23L, "ag2702C11000", SimSide.BUY, 100.5, 1,
            false, SimTimeInForce.FAK), 1L);
        assertEquals(SimOrderStatus.CANCELED, buy.status());
        assertEquals(0, buy.filledQty());
        SimOrderUpdate fok = cross.submit(new SimOrderRequest(24L, "ag2702C11000", SimSide.SELL, 100.5, 1,
            false, SimTimeInForce.FOK), 2L);
        assertEquals(SimOrderStatus.CANCELED, fok.status());
        assertEquals(0, cross.position("ag2702C11000").netQty());
    }

    @Test
    void crossNeedsAQuotedOppositeSide() {
        SimExchange cross = new SimExchange(1_000_000, 0.0, SimExchange.MatchRule.CROSS);
        cross.updateMarketData(new SimMarketData("ag2702P9000",
            new double[]{5.0}, new int[]{3}, new double[]{0.0}, new int[]{0}));
        SimOrderUpdate buy = cross.submit(new SimOrderRequest(25L, "ag2702P9000", SimSide.BUY, 50.0, 1,
            false, SimTimeInForce.FAK), 1L);
        assertEquals(SimOrderStatus.CANCELED, buy.status());
    }

    @Test
    void crossFillsARestingDayOrderWhenTheQuoteComesToIt() {
        SimExchange cross = crossExchange();
        SimOrderUpdate resting = cross.submit(new SimOrderRequest(26L, "ag2702C11000", SimSide.BUY, 100.5, 2,
            false, SimTimeInForce.DAY), 1L);
        assertEquals(SimOrderStatus.OPEN, resting.status());
        var results = cross.updateMarketData(new SimMarketData("ag2702C11000",
            new double[]{99.0}, new int[]{1}, new double[]{100.5}, new int[]{1}));
        assertEquals(1, results.size());
        assertEquals(SimOrderStatus.FILLED, results.get(0).update().status());
        assertEquals(100.5, results.get(0).fills().get(0).price(), 1e-9);
        assertEquals(2, cross.position("ag2702C11000").netQty());
    }
}
