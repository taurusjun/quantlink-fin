package com.quantlink.fin.runtime.panel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Last trading day of an option on a futures contract, from the exchange rule
 * and the trading calendar.
 */
public final class OptionExpiry {
    private OptionExpiry() {
    }

    private static final Pattern FUTURES = Pattern.compile("^[A-Za-z]+(\\d{4})$");

    /** Delivery month of a futures code such as {@code ag2702}. */
    public static YearMonth deliveryMonth(String underlyingId) {
        Matcher matcher = FUTURES.matcher(underlyingId == null ? "" : underlyingId.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("not a futures code: " + underlyingId);
        }
        return YearMonth.of(2000 + Integer.parseInt(matcher.group(1).substring(0, 2)),
            Integer.parseInt(matcher.group(1).substring(2)));
    }

    /**
     * Expiry of a SHFE option: the fifth-to-last trading day of the month
     * before the delivery month of its futures contract.
     *
     * @param tradingDays trading days of that month, holidays excluded
     * @throws IllegalArgumentException when the month has fewer than five trading days
     */
    public static LocalDate shfe(YearMonth delivery, Collection<LocalDate> tradingDays) {
        YearMonth month = delivery.minusMonths(1);
        LocalDate fifthToLast = null;
        int seen = 0;
        for (LocalDate day = month.atEndOfMonth(); !day.isBefore(month.atDay(1)); day = day.minusDays(1)) {
            if (tradingDays.contains(day) && ++seen == 5) {
                fifthToLast = day;
                break;
            }
        }
        if (fifthToLast == null) {
            throw new IllegalArgumentException("calendar has fewer than five trading days in " + month);
        }
        return fifthToLast;
    }
}
