package com.quantlink.fin.runtime.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.OptionQuote;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Turns one quote-center market-data message into an {@link OptionQuote}.
 *
 * <p>The quote center sends JSON text frames. A market-data message carries ten
 * price and quantity levels as arrays, an empty level is the number {@code 0.0},
 * and the time of the state is {@code ActionDay + TimeStamp}, where the time
 * stamp is the service's own receive time with six fractional digits.</p>
 */
public final class QuoteCenterMessageParser {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Message types of the quote center as it sends them in {@code MsgType}. */
    public static final int LOGIN_RSP = 0x00080002;
    public static final int SUB_RSP = 0x00080004;
    public static final int MARKET_DATA = 0x00080088;

    private QuoteCenterMessageParser() {
    }

    /**
     * A parsed message.
     *
     * @param kind         raw {@code MsgType}, -1 when the frame is not JSON
     * @param snapshot     true when the message is part of the burst the service
     *                     sends right after a subscription, i.e. its cached last
     *                     state of the contract rather than a change it just saw
     */
    public record Parsed(int kind, String instrumentId, OptionQuote quote, boolean snapshot) {
        public boolean isMarketData() {
            return kind == MARKET_DATA && instrumentId != null && quote != null;
        }

        public Parsed inSnapshot() {
            return new Parsed(kind, instrumentId, quote, true);
        }
    }

    public static Parsed parse(String text) {
        try {
            JsonNode node = JSON.readTree(text);
            int kind = node.path("MsgType").asInt(-1);
            if (kind != MARKET_DATA) return new Parsed(kind, null, null, false);
            String instrumentId = node.path("ContractCode").asText(null);
            if (instrumentId == null || instrumentId.isBlank()) {
                return new Parsed(kind, null, null, false);
            }
            int tradingDay = day(node.path("TradingDay"));
            if (tradingDay == 0) return new Parsed(kind, instrumentId, null, false);
            return new Parsed(kind, instrumentId, new OptionQuote(
                price(node.path("BidPriceList"), 0), quantity(node.path("BidVolumeList"), 0),
                price(node.path("AskPriceList"), 0), quantity(node.path("AskVolumeList"), 0),
                number(node, "LastPrice"),
                (long) number(node, "Volume"),
                number(node, "Position"),
                number(node, "UpperLimitPrice"),
                number(node, "LowerLimitPrice"),
                eventTime(node, tradingDay), tradingDay, 0), false);
        } catch (Exception ex) {
            return new Parsed(-1, null, null, false);
        }
    }

    private static long eventTime(JsonNode node, int tradingDay) {
        int day = day(node.path("ActionDay")) != 0 ? day(node.path("ActionDay")) : tradingDay;
        LocalDate date = LocalDate.of(day / 10_000, day / 100 % 100, day % 100);
        String stamp = String.valueOf(node.path("TimeStamp").asLong(0));
        // the time stamp has no fixed width: pad to HHMMSSffffff
        StringBuilder padded = new StringBuilder(12);
        for (int i = stamp.length(); i < 12; i++) padded.append('0');
        padded.append(stamp);
        String text = padded.toString();
        int hour = Integer.parseInt(text.substring(0, 2));
        int minute = Integer.parseInt(text.substring(2, 4));
        int second = Integer.parseInt(text.substring(4, 6));
        long micros = Long.parseLong(text.substring(6));
        return LocalDateTime.of(date, LocalTime.of(hour, minute, second))
            .atZone(ZONE).toInstant().toEpochMilli() + micros / 1000;
    }

    private static int day(JsonNode value) {
        String text = value.asText("");
        return text.matches("\\d{8}") ? Integer.parseInt(text) : 0;
    }

    /** A level of the book; anything that is not a positive finite number is an empty level. */
    private static double price(JsonNode levels, int index) {
        if (levels == null || !levels.isArray() || index >= levels.size()) return 0;
        JsonNode value = levels.get(index);
        if (value == null || !value.isNumber()) return 0;
        double parsed = value.asDouble();
        return Double.isFinite(parsed) && parsed > 0 ? parsed : 0;
    }

    private static int quantity(JsonNode levels, int index) {
        if (levels == null || !levels.isArray() || index >= levels.size()) return 0;
        JsonNode value = levels.get(index);
        if (value == null || !value.isNumber()) return 0;
        return Math.max(0, value.asInt());
    }

    private static double number(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) return 0;
        double parsed = value.asDouble();
        return Double.isFinite(parsed) && parsed > 0 ? parsed : 0;
    }
}
