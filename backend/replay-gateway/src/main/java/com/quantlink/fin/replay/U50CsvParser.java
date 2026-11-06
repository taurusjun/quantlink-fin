package com.quantlink.fin.replay;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

public final class U50CsvParser {
    public static final int COLUMNS = 43;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Pattern OPTION = Pattern.compile("(?i).*(?:\\d[cp]\\d+|-[cp]-).*");
    private static final DateTimeFormatter WITH_MILLIS =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final DateTimeFormatter WITHOUT_MILLIS =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private U50CsvParser() {
    }

    public static boolean isHeader(String[] cols) {
        return cols.length > 0 && "InstrumentID".equalsIgnoreCase(cols[0].trim());
    }

    public static ReplayTick parse(String line) {
        String[] c = line.split(",", -1);
        if (c.length < COLUMNS) {
            throw new IllegalArgumentException("expected " + COLUMNS + " columns, got " + c.length);
        }
        String instrumentId = c[0].trim();
        if (instrumentId.isEmpty()) {
            throw new IllegalArgumentException("empty instrument id");
        }

        double[] bidPrices = new double[5];
        int[] bidQtys = new int[5];
        double[] askPrices = new double[5];
        int[] askQtys = new int[5];
        for (int i = 0; i < 5; i++) {
            bidPrices[i] = d(c[9 + i * 2]);
            bidQtys[i] = i32(c[10 + i * 2]);
            askPrices[i] = d(c[19 + i * 2]);
            askQtys[i] = i32(c[20 + i * 2]);
        }

        return new ReplayTick(
            instrumentId,
            c[1].trim(),
            epochNanos(c[2].trim()),
            d(c[4]),
            i64(c[7]),
            d(c[6]),
            bidPrices,
            bidQtys,
            askPrices,
            askQtys,
            d(c[30]),
            d(c[36]),
            d(c[37]),
            OPTION.matcher(instrumentId).matches()
        );
    }

    static long epochNanos(String value) {
        if (value.isEmpty()) {
            return 0L;
        }
        LocalDateTime dt;
        try {
            dt = LocalDateTime.parse(value, WITH_MILLIS);
        } catch (RuntimeException e) {
            dt = LocalDateTime.parse(value, WITHOUT_MILLIS);
        }
        return dt.atZone(SHANGHAI).toInstant().toEpochMilli() * 1_000_000L;
    }

    private static double d(String value) {
        return value == null || value.isBlank() ? 0.0 : Double.parseDouble(value.trim());
    }

    private static int i32(String value) {
        return value == null || value.isBlank() ? 0 : Integer.parseInt(value.trim());
    }

    private static long i64(String value) {
        return value == null || value.isBlank() ? 0L : Long.parseLong(value.trim());
    }
}
