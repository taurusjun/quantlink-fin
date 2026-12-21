package com.quantlink.fin.runtime.quote;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuoteCenterMessageParserTest {
    /** A futures message as the live feed returned it for ag2702 on 2026-12-07. */
    private static final String FUTURES = "{\"ActionDay\":20261207,\"AskPriceList\":[10951.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0],"
        + "\"AskVolumeList\":[6,0,0,0,0,0,0,0,0,0],\"BidPriceList\":[10948.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0],"
        + "\"BidVolumeList\":[1,0,0,0,0,0,0,0,0,0],\"ClosePrice\":0.0,\"ContractCode\":\"ag2702\",\"ContractName\":\"ag2702\","
        + "\"HighestPrice\":11074.0,\"LastPrice\":10950.0,\"LowerLimitPrice\":8661.0,\"LowestPrice\":10273.0,\"MarketType\":6,"
        + "\"MsgType\":524424,\"OpenPrice\":10308.0,\"Position\":290423,\"PreClosePrice\":0.0,\"PrePosition\":291924,"
        + "\"PreSettlePrice\":10827.0,\"SettlePrice\":0.0,\"TimeStamp\":101352548181,\"TradingDay\":20261207,"
        + "\"UpperLimitPrice\":12992.0,\"Volume\":1242564}";

    private static final String LOGIN_OK = "{\"Code\":0,\"Msg\":\"login success\",\"MsgType\":524290,\"UserName\":\"u\"}";

    @Test
    void aMarketDataMessageBecomesAQuote() {
        QuoteCenterMessageParser.Parsed parsed = QuoteCenterMessageParser.parse(FUTURES);
        assertTrue(parsed.isMarketData());
        assertEquals("ag2702", parsed.instrumentId());
        assertEquals(10948.0, parsed.quote().bid());
        assertEquals(1, parsed.quote().bidQty());
        assertEquals(10951.0, parsed.quote().ask());
        assertEquals(6, parsed.quote().askQty());
        assertEquals(10950.0, parsed.quote().lastPrice());
        assertEquals(1242564, parsed.quote().volume());
        assertEquals(290423.0, parsed.quote().openInterest());
        assertEquals(12992.0, parsed.quote().upperLimit());
        assertEquals(8661.0, parsed.quote().lowerLimit());
        assertEquals(20261207, parsed.quote().tradingDay());
    }

    @Test
    void theServerTimeStampBecomesTheEventTime() {
        QuoteCenterMessageParser.Parsed parsed = QuoteCenterMessageParser.parse(FUTURES);
        // 2026-12-07 10:13:52.548181 Asia/Shanghai
        assertEquals(1796609632548L, parsed.quote().eventTimeMs());
    }

    @Test
    void anElevenDigitTimeStampIsPadded() {
        String shortStamp = FUTURES.replace("101352548181", "95003038631");
        // 09:50:03.038631 Asia/Shanghai on 2026-12-07 is 01:50:03.038Z
        assertEquals(1796608203038L,
            QuoteCenterMessageParser.parse(shortStamp).quote().eventTimeMs());
    }

    @Test
    void aZeroLevelIsEmpty() {
        String noAsk = FUTURES.replace("[10951.0,0.0", "[0.0,0.0").replace("[6,0,0,0,0,0,0,0,0,0]", "[0,0,0,0,0,0,0,0,0,0]");
        assertFalse(QuoteCenterMessageParser.parse(noAsk).quote().hasAsk());
        assertTrue(QuoteCenterMessageParser.parse(noAsk).quote().hasBid());
    }

    @Test
    void repliesAreRecognisedButAreNotQuotes() {
        QuoteCenterMessageParser.Parsed login = QuoteCenterMessageParser.parse(LOGIN_OK);
        assertEquals(QuoteCenterMessageParser.LOGIN_RSP, login.kind());
        assertFalse(login.isMarketData());
        assertNull(login.quote());
    }

    @Test
    void garbageIsNotAQuote() {
        assertFalse(QuoteCenterMessageParser.parse("not json").isMarketData());
        assertFalse(QuoteCenterMessageParser.parse("{\"MsgType\":524424}").isMarketData());
    }
}
