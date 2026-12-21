package com.quantlink.fin.runtime.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.runtime.panel.OptionQuote;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns one Redis snapshot record into an {@link OptionQuote}.
 *
 * <p>The snapshot is the CTP depth-market-data struct stored as JSON, with its
 * own conventions: prices are strings with four decimals, an empty level is
 * the string {@code "NaN"} on some exchanges and {@code "0.0000"} on others,
 * and the time of the state is {@code ActionDay + UpdateTime + UpdateMillisec}
 * in exchange local time.</p>
 */
public final class RedisRecordParser {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper JSON = new ObjectMapper();

    private RedisRecordParser() {
    }

    /** Parsed record; {@code quote} is null when the record has no usable trading day. */
    public record Parsed(String instrumentId, OptionQuote quote) {
    }

    /**
     * Parses a record stored under {@code key}. The snapshot carries no
     * instrument id of its own, so the key is the id.
     */
    public static Parsed parse(String key, String json) {
        try {
            JsonNode node = JSON.readTree(json);
            if (key == null || key.isBlank()) return new Parsed(null, null);
            int tradingDay = day(text(node, "TradingDay"));
            if (tradingDay == 0) return new Parsed(key, null);
            return new Parsed(key, new OptionQuote(
                price(node, "BidPrice1"), quantity(node, "BidVolume1"),
                price(node, "AskPrice1"), quantity(node, "AskVolume1"),
                price(node, "LastPrice"),
                (long) quantity(node, "Volume"),
                price(node, "OpenInterest"),
                price(node, "UpperLimitPrice"),
                price(node, "LowerLimitPrice"),
                eventTime(node, tradingDay), tradingDay, 0));
        } catch (Exception ex) {
            return new Parsed(key, null);
        }
    }

    /** A futures record's previous settlement price and the trading day it belongs to. */
    public record Settlement(int tradingDay, double preSettlement) {
    }

    /**
     * The previous settlement price in a depth record, or null when the record
     * has no trading day or no usable price. The caller checks the trading day:
     * a record left over from yesterday carries yesterday's anchor.
     */
    public static Settlement settlement(String json) {
        try {
            JsonNode node = JSON.readTree(json);
            int tradingDay = day(text(node, "TradingDay"));
            double price = price(node, "PreSettlementPrice");
            if (tradingDay == 0 || !(price > 0)) return null;
            return new Settlement(tradingDay, price);
        } catch (Exception ex) {
            return null;
        }
    }

    private static long eventTime(JsonNode node, int tradingDay) {
        String actionDay = text(node, "ActionDay");
        String updateTime = text(node, "UpdateTime");
        if (updateTime == null) return 0;
        int day = day(actionDay) != 0 ? day(actionDay) : tradingDay;
        LocalDate date = LocalDate.of(day / 10_000, day / 100 % 100, day % 100);
        String[] parts = updateTime.split(":");
        int hour = parts.length > 0 ? Integer.parseInt(parts[0]) : 0;
        int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
        int second = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
        int millis = (int) quantity(node, "UpdateMillisec");
        return LocalDateTime.of(date, LocalTime.of(hour, minute, second))
            .atZone(ZONE).toInstant().toEpochMilli() + millis;
    }

    private static int day(String value) {
        if (value == null || !value.matches("\\d{8}")) return 0;
        return Integer.parseInt(value);
    }

    /** A price that is NaN, blank or unparsable is an empty level: 0. */
    static double price(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return 0;
        String text = value.asText();
        if (text.isBlank() || "NaN".equalsIgnoreCase(text) || "nan".equals(text)) return 0;
        try {
            double parsed = Double.parseDouble(text);
            return Double.isFinite(parsed) && parsed > 0 ? parsed : 0;
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    static int quantity(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return 0;
        if (value.isNumber()) return Math.max(0, (int) value.asLong());
        String text = value.asText();
        if (text.isBlank() || "NaN".equalsIgnoreCase(text)) return 0;
        try {
            return Math.max(0, (int) Double.parseDouble(text));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    /** Option code of a SHFE-style chain: {@code ag2702C11000}. */
    private static final Pattern OPTION = Pattern.compile("^(.+?)(\\d{4})([CP])(\\d+(?:\\.\\d+)?)$");

    /** Contract terms read from the instrument code, or null when the code is not an option of the chain. */
    public record Terms(String instrumentId, boolean call, double strike) {
    }

    /**
     * Terms of an option of {@code underlyingId}, or null. The underlying id is
     * the product followed by four digits ({@code ag2702}); an option appends
     * the side letter and the strike.
     */
    public static Terms optionTerms(String instrumentId, String underlyingId) {
        if (instrumentId == null || !instrumentId.startsWith(underlyingId)) return null;
        Matcher matcher = OPTION.matcher(instrumentId);
        if (!matcher.matches()) return null;
        return new Terms(instrumentId, "C".equals(matcher.group(3)),
            Double.parseDouble(matcher.group(4)));
    }
}
