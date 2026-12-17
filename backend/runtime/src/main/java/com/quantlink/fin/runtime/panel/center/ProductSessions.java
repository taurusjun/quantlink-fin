package com.quantlink.fin.runtime.panel.center;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The session clock the centre's EMA runs on: a port of the research's
 * {@code quoting/sessions.py}, table included.
 *
 * <p>The half-life of the centre is one trading day of the product, counted in
 * trading seconds only. Lunch, the overnight gap and weekends add nothing, so
 * the centre opens every session at yesterday's close level instead of being
 * reset by a long wall-clock gap. A day is the sum of the product's sessions:
 * al 27900 s, ag/au 33300 s, most DCE/CZCE/SHFE products 20700 s, products
 * without a night session 13500 s.</p>
 *
 * <p>The table is the research's, not the exchange's phase list the panel
 * otherwise uses: the half-life the research calibrated is defined by these
 * minutes, and a product missing here has no calibrated centre. Times are
 * wall-clock minutes, half open; a night session belongs to the next trading
 * day and its start is the day's anchor.</p>
 */
public final class ProductSessions {
    private static final int[][] DAY = {{9 * 60, 10 * 60 + 15}, {10 * 60 + 30, 11 * 60 + 30},
        {13 * 60 + 30, 15 * 60}};
    private static final int[][] NIGHT_2300 = {{21 * 60, 23 * 60}};
    private static final int[][] NIGHT_0100 = {{21 * 60, 24 * 60}, {0, 60}};
    private static final int[][] NIGHT_0230 = {{21 * 60, 24 * 60}, {0, 2 * 60 + 30}};
    private static final Map<String, int[][]> TABLE = new HashMap<>();

    static {
        TABLE.put("ag", join(NIGHT_0230, DAY));
        for (String product : List.of("eg", "ta", "ru", "sh", "jm", "fg", "sa", "cf", "sr",
            "y", "p", "c", "i", "m", "ma", "eb", "bz", "pg", "pl", "px", "v", "br", "pp", "l",
            "bu", "lu", "fu", "hc", "rb", "j", "oi", "rm")) {
            TABLE.put(product, join(NIGHT_2300, DAY));
        }
        for (String product : List.of("cu", "al", "sn", "ni", "zn", "ao")) {
            TABLE.put(product, join(NIGHT_0100, DAY));
        }
        for (String product : List.of("au", "sc")) {
            TABLE.put(product, join(NIGHT_0230, DAY));
        }
        for (String product : List.of("lc", "lh", "pt", "pd", "ps")) {
            TABLE.put(product, DAY);
        }
    }

    private final String product;
    private final int[][] wallClock;
    /** Segments shifted so the anchor is minute 0, ascending. */
    private final double[][] anchored;
    private final int anchor;
    private final double daySeconds;

    private ProductSessions(String product, int[][] wallClock) {
        this.product = product;
        this.wallClock = wallClock;
        this.anchor = wallClock[0][0];
        List<double[]> shifted = new ArrayList<>();
        double total = 0;
        for (int[] segment : wallClock) {
            shifted.add(new double[]{offset(segment[0]), offset(segment[1])});
            total += segment[1] - segment[0];
        }
        shifted.sort((a, b) -> Double.compare(a[0], b[0]));
        this.anchored = shifted.toArray(new double[0][]);
        this.daySeconds = total * 60.0;
    }

    /** The sessions of {@code product} (case insensitive); throws for a product the research never registered. */
    public static ProductSessions of(String product) {
        String key = product.toLowerCase(Locale.ROOT);
        int[][] sessions = TABLE.get(key);
        if (sessions == null) {
            throw new IllegalArgumentException("no registered trading sessions for product " + key);
        }
        return new ProductSessions(key, sessions);
    }

    /** True when the research registered {@code product}. */
    public static boolean known(String product) {
        return TABLE.containsKey(product.toLowerCase(Locale.ROOT));
    }

    public String product() {
        return product;
    }

    /** Trading seconds of one day. */
    public double daySeconds() {
        return daySeconds;
    }

    /** The centre's EMA half-life: one trading day, in trading seconds. */
    public double halfLifeSeconds() {
        return 1.0 * daySeconds;
    }

    /**
     * Trading seconds elapsed since the anchor of the trading day {@code time}
     * belongs to; the gaps between sessions add nothing.
     */
    public double sessionSeconds(LocalDateTime time) {
        LocalDateTime shifted = time.minusMinutes(anchor);
        LocalDateTime start = shifted.toLocalDate().atStartOfDay().plusMinutes(anchor);
        if (time.isBefore(start)) start = start.minusDays(1);
        double minutes = Duration.between(start, time).toNanos() / 60e9;
        double total = 0;
        for (double[] segment : anchored) {
            total += Math.max(Math.min(minutes, segment[1]) - segment[0], 0.0) * 60.0;
        }
        return total;
    }

    /** True when {@code time} falls inside one of the product's sessions. */
    public boolean inSession(LocalDateTime time) {
        double minute = time.getHour() * 60 + time.getMinute() + time.getSecond() / 60.0;
        for (int[] segment : wallClock) {
            if (segment[0] <= minute && minute < segment[1]) return true;
        }
        return false;
    }

    private double offset(int minute) {
        return minute >= anchor ? minute - anchor : minute + (1440 - anchor);
    }

    private static int[][] join(int[][] night, int[][] day) {
        int[][] out = new int[night.length + day.length][];
        System.arraycopy(night, 0, out, 0, night.length);
        System.arraycopy(day, 0, out, night.length, day.length);
        return out;
    }
}
