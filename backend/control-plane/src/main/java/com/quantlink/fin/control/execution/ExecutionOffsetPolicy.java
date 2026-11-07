package com.quantlink.fin.control.execution;

import java.util.List;
import java.util.Locale;

/**
 * Resolves a semantic OPEN/CLOSE intent into the single CTP offset that the
 * exchange expects. This mirrors quantlink-trading's ORS SetCombOffsetFlag
 * behaviour: business code does not choose CLOSE_TODAY/CLOSE_YESTERDAY.
 */
public final class ExecutionOffsetPolicy {
    public record Resolution(String offset, boolean allowed, String reason) {
    }

    private ExecutionOffsetPolicy() {
    }

    public static Resolution resolve(String exchange, String requestedOffset, String side, int qty,
                                     int todayLong, int todayShort, int yesterdayLong, int yesterdayShort) {
        String requested = normalize(requestedOffset);
        String normalizedExchange = exchange == null ? "" : exchange.trim().toUpperCase(Locale.ROOT);
        boolean splitTodayYesterday = "SHFE".equals(normalizedExchange) || "INE".equals(normalizedExchange);
        int todayCloseable = "B".equalsIgnoreCase(side) ? todayShort : todayLong;
        int yesterdayCloseable = "B".equalsIgnoreCase(side) ? yesterdayShort : yesterdayLong;
        int totalCloseable = todayCloseable + yesterdayCloseable;

        if ("OPEN".equals(requested)) {
            return new Resolution("OPEN", true, "");
        }
        if (!"CLOSE".equals(requested) && !"CLOSE_TODAY".equals(requested)
            && !"CLOSE_YESTERDAY".equals(requested)) {
            return new Resolution("OPEN", false, "开平必须为 OPEN/CLOSE/CLOSE_TODAY/CLOSE_YESTERDAY");
        }
        if (!splitTodayYesterday) {
            if (!"CLOSE".equals(requested)) {
                return new Resolution("CLOSE", false, normalizedExchange + " 不支持平今/平昨，请使用 CLOSE");
            }
            if (qty > totalCloseable) {
                return new Resolution("CLOSE", false,
                    "可平仓位不足：需要 " + qty + "，可平 " + totalCloseable);
            }
            return new Resolution("CLOSE", true, "");
        }

        if ("CLOSE_TODAY".equals(requested)) {
            if (qty > todayCloseable) {
                return new Resolution("CLOSE_TODAY", false,
                    "今仓不足：需要 " + qty + "，可平今 " + todayCloseable);
            }
            return new Resolution("CLOSE_TODAY", true, "");
        }
        if ("CLOSE_YESTERDAY".equals(requested)) {
            if (qty > yesterdayCloseable) {
                return new Resolution("CLOSE_YESTERDAY", false,
                    "昨仓不足：需要 " + qty + "，可平昨 " + yesterdayCloseable);
            }
            return new Resolution("CLOSE_YESTERDAY", true, "");
        }

        // Generic CLOSE: choose one offset, do not split by default.
        if (qty <= todayCloseable) {
            return new Resolution("CLOSE_TODAY", true, "");
        }
        if (qty <= yesterdayCloseable) {
            return new Resolution("CLOSE_YESTERDAY", true, "");
        }
        if (qty <= totalCloseable) {
            return new Resolution("CLOSE", false,
                "单笔不拆单：需要 " + qty + "，今 " + todayCloseable + "，昨 " + yesterdayCloseable
                    + "；请启用 SPLIT 或分两笔平仓");
        }
        return new Resolution("CLOSE", false,
            "今昨合计可平不足：需要 " + qty + "，今 " + todayCloseable + "，昨 " + yesterdayCloseable);
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? "OPEN" : value.trim().toUpperCase(Locale.ROOT);
    }
}
