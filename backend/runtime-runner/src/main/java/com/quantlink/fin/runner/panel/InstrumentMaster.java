package com.quantlink.fin.runner.panel;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Option expiry dates taken from the venue's own instrument master, rather than
 * derived from a calendar rule.
 *
 * <p>Why this exists: each exchange expires its options on a different day —
 * SHFE on the fifth-to-last trading day of the month before delivery, GFEX one
 * month ahead, CZCE, DCE and CFFEX on their own dates. Deriving one from a
 * single rule gets the others wrong. Measured against the master, the SHFE rule
 * put CZCE's January options two weeks late, DCE's nine days late, and kept
 * showing GFEX's lc2701 after it had already expired.</p>
 *
 * <p>The master is the {@code tbinstrument_info} export: a pipe or comma
 * separated file with {@code instrument_id} and {@code expire_date} columns,
 * and {@code price_tick} for the options' minimum price change, which the quote
 * centre's band needs (one tick of premium is the narrowest band that means
 * anything).
 * The panel reads it as a file, so no database credential enters the process.
 * When the file is absent or a product is missing from it, the caller falls back
 * to the calendar rule, which is right for SHFE.</p>
 */
public final class InstrumentMaster {
    private static final Pattern MONTH = Pattern.compile("^[A-Za-z]+(\\d{3,4})");
    /** An option code in any exchange's spelling: {@code ag2702C11000}, {@code i2511-C-620}. */
    private static final Pattern OPTION = Pattern.compile("^[A-Za-z]+\\d{3,4}-?[CPcp]-?\\d");

    /** Expiry dates by product and month, e.g. {@code ag 2701 -> 2026-12-25}. */
    private final Map<String, Map<Integer, LocalDate>> byProduct = new HashMap<>();
    /** The options' price tick by product and month, e.g. {@code au 2702 -> 0.02}. */
    private final Map<String, Map<Integer, Double>> optionTicks = new HashMap<>();

    private InstrumentMaster() {
    }

    /** An empty master: every lookup misses and the caller falls back. */
    public static InstrumentMaster empty() {
        return new InstrumentMaster();
    }

    /**
     * Reads the master export. Rows are identified by header name, so both the
     * pipe-separated {@code .txt} schema dump and the comma-separated CSV work.
     */
    public static InstrumentMaster load(Path file) throws IOException {
        InstrumentMaster master = new InstrumentMaster();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null) return master;
            char separator = header.indexOf('|') > header.indexOf(',') ? '|' : ',';
            List<String> columns = split(header, separator);
            int idAt = indexOf(columns, "instrument_id");
            int dateAt = indexOf(columns, "expire_date");
            int productAt = indexOf(columns, "product_id");
            int tickAt = indexOf(columns, "price_tick");
            if (idAt < 0 || dateAt < 0) {
                throw new IOException("instrument master has no instrument_id / expire_date: " + file);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> cells = split(line, separator);
                if (cells.size() <= Math.max(idAt, dateAt)) continue;
                String instrumentId = cells.get(idAt).trim();
                String expiry = cells.get(dateAt).trim();
                if (instrumentId.isEmpty() || expiry.isEmpty()) continue;
                LocalDate date;
                try {
                    date = LocalDate.parse(expiry);
                } catch (DateTimeParseException ex) {
                    continue;
                }
                String product = productAt >= 0 && cells.size() > productAt
                    ? productOf(cells.get(productAt).trim(), instrumentId)
                    : productOf("", instrumentId);
                Integer month = monthOf(instrumentId);
                if (product == null || month == null) continue;
                // the same month is listed many times, once per strike
                master.byProduct
                    .computeIfAbsent(product, key -> new HashMap<>())
                    .merge(month, date, (left, right) -> left.isBefore(right) ? left : right);
                double tick = tickAt >= 0 && cells.size() > tickAt ? tick(cells.get(tickAt)) : Double.NaN;
                if (tick > 0 && OPTION.matcher(instrumentId).find()) {
                    // every strike of a month trades on one tick; should two rows
                    // disagree, the finer one keeps the band floor conservative
                    master.optionTicks
                        .computeIfAbsent(product, key -> new HashMap<>())
                        .merge(month, tick, Math::min);
                }
            }
        }
        return master;
    }

    /**
     * The product a row belongs to. The master spells it several ways:
     * {@code ag_o} and {@code lc_p} for most exchanges, {@code MAC} / {@code MAP}
     * for CZCE, and plain {@code ag} for futures. All reduce to the letters a
     * contract code starts with.
     */
    static String productOf(String productId, String instrumentId) {
        String candidate = productId.toLowerCase(Locale.ROOT).split("_")[0];
        if (!candidate.isEmpty()) {
            // CZCE: MA C / MA P carry the side in the product id
            for (String suffix : List.of("c", "p")) {
                if (candidate.length() > 2 && candidate.endsWith(suffix)) {
                    return candidate.substring(0, candidate.length() - 1);
                }
            }
            return candidate;
        }
        Matcher matcher = MONTH.matcher(instrumentId);
        if (!matcher.find()) return null;
        return instrumentId.substring(0, matcher.start(1)).toLowerCase(Locale.ROOT);
    }

    /** The year-month of an option contract as {@code yymm}, or null when it has none. */
    static Integer monthOf(String instrumentId) {
        Matcher matcher = MONTH.matcher(instrumentId);
        if (!matcher.find()) return null;
        String digits = matcher.group(1);
        return digits.length() == 3 ? 2000 + Integer.parseInt(digits) : Integer.parseInt(digits);
    }

    /** True when the master has an expiry for this product and month. */
    public boolean has(String product, int month) {
        Map<Integer, LocalDate> months = byProduct.get(product);
        return months != null && months.containsKey(month);
    }

    /** The expiry the master states, or null when it does not list the month. */
    public LocalDate expiry(String product, int month) {
        Map<Integer, LocalDate> months = byProduct.get(product);
        return months == null ? null : months.get(month);
    }

    /** The options' minimum price change of a product and month, or NaN when the master has none. */
    public double optionTick(String product, int month) {
        Map<Integer, Double> months = optionTicks.get(product);
        Double tick = months == null ? null : months.get(month);
        return tick == null ? Double.NaN : tick;
    }

    private static double tick(String cell) {
        try {
            return Double.parseDouble(cell.trim());
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    /** How many products the master covers, for the startup log. */
    public int products() {
        return byProduct.size();
    }

    private static int indexOf(List<String> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            String column = columns.get(i).trim().replace("\uFEFF", "");
            if (column.equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    /** Splits one line, honouring the quoting the export uses. */
    private static List<String> split(String line, char separator) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == separator && !quoted) {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString());
        return cells;
    }
}
