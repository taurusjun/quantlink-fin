package com.quantlink.fin.runtime.quote;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedisRecordParserTest {
    /** A record as the live feed returned it for ag2702C11000 on 2026-12-07. */
    private static final String OPTION = "{\"ActionDay\":\"20261207\",\"AskPrice1\":\"862.5000\","
        + "\"AskPrice2\":\"NaN\",\"AskVolume1\":2,\"AskVolume2\":0,\"AveragePrice\":\"11390.1718\","
        + "\"BidPrice1\":\"835.0000\",\"BidPrice2\":\"NaN\",\"BidVolume1\":2,\"BidVolume2\":0,"
        + "\"ClosePrice\":\"NaN\",\"ExchangeID\":\"SHFE\",\"ExchangeInstID\":\"\",\"LastPrice\":\"850.0000\","
        + "\"LowerLimitPrice\":\"0.5000\",\"OpenInterest\":\"2522.0000\",\"OpenPrice\":\"578.0000\","
        + "\"PreSettlementPrice\":\"860.0000\",\"TradingDay\":\"20261207\",\"Turnover\":\"87841005.0000\","
        + "\"UpdateMillisec\":500,\"UpdateTime\":\"10:15:00\",\"UpperLimitPrice\":\"3025.0000\",\"Volume\":7712}";

    @Test
    void aRecordIsReadIntoAQuote() {
        RedisRecordParser.Parsed parsed = RedisRecordParser.parse("ag2702C11000", OPTION);
        assertEquals("ag2702C11000", parsed.instrumentId());
        assertEquals(835.0, parsed.quote().bid());
        assertEquals(2, parsed.quote().bidQty());
        assertEquals(862.5, parsed.quote().ask());
        assertEquals(2, parsed.quote().askQty());
        assertEquals(850.0, parsed.quote().lastPrice());
        assertEquals(7712, parsed.quote().volume());
        assertEquals(2522.0, parsed.quote().openInterest());
        assertEquals(3025.0, parsed.quote().upperLimit());
        assertEquals(0.5, parsed.quote().lowerLimit());
        assertEquals(20261207, parsed.quote().tradingDay());
        assertTrue(parsed.quote().hasBid());
        assertTrue(parsed.quote().hasAsk());
    }

    @Test
    void theExchangeTimeBecomesTheEventTime() {
        RedisRecordParser.Parsed parsed = RedisRecordParser.parse("ag2702C11000", OPTION);
        // 2026-12-07 10:15:00.500 Asia/Shanghai is 2026-12-07T02:15:00.500Z
        assertEquals(1796609700500L, parsed.quote().eventTimeMs());
    }

    @Test
    void nanIsAnEmptyLevel() {
        String noBid = OPTION.replace("\"BidPrice1\":\"835.0000\"", "\"BidPrice1\":\"NaN\"")
            .replace("\"BidVolume1\":2", "\"BidVolume1\":0");
        RedisRecordParser.Parsed parsed = RedisRecordParser.parse("ag2702C9500", noBid);
        assertEquals(0, parsed.quote().bid());
        assertFalse(parsed.quote().hasBid());
        assertTrue(parsed.quote().hasAsk());
    }

    @Test
    void aZeroPriceIsAnEmptyLevel() {
        String zero = OPTION.replace("\"AskPrice1\":\"862.5000\"", "\"AskPrice1\":\"0.0000\"");
        assertFalse(RedisRecordParser.parse("ag2702C11000", zero).quote().hasAsk());
    }

    @Test
    void theKeyIsTheInstrumentIdBecauseTheRecordHasNone() {
        // the record carries no InstrumentID field, so the key is the only id
        assertNull(RedisRecordParser.parse(null, OPTION).instrumentId());
        assertEquals("ag2702C11000", RedisRecordParser.parse("ag2702C11000", OPTION).instrumentId());
    }

    @Test
    void anUnreadableRecordIsRejectedNotGuessed() {
        assertNull(RedisRecordParser.parse("ag2702C11000", "not json").quote());
        // a record without a trading day is not a state of any day
        assertNull(RedisRecordParser.parse("ag2702C11000", "{\"ActionDay\":\"20261207\"}").quote());
    }

    @Test
    void optionTermsComeFromTheCode() {
        RedisRecordParser.Terms call = RedisRecordParser.optionTerms("ag2702C11000", "ag2702");
        assertTrue(call.call());
        assertEquals(11000, call.strike());
        RedisRecordParser.Terms put = RedisRecordParser.optionTerms("ag2702P812", "ag2702");
        assertFalse(put.call());
        assertEquals(812, put.strike());
    }

    @Test
    void theUnderlyingItselfAndForeignContractsAreNotOptions() {
        assertNull(RedisRecordParser.optionTerms("ag2702", "ag2702"));
        assertNull(RedisRecordParser.optionTerms("au2702C812", "ag2702"));
        assertNull(RedisRecordParser.optionTerms("lc2702-C-91000", "lc2702"));
    }
}
