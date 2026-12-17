package com.quantlink.fin.runtime.panel.center;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Each product's typical daily move of its 1M ATM implied vol, the scale the
 * band's sigma floors are set from ({@code d_build.sigma_iv_frac}).
 *
 * <p>Read from {@code /panel/iv_prior.csv}, exported from the research's
 * {@code iv_prior_all.parquet} by {@code tools/market-data/export_iv_prior.py}.
 * The table is in vol points; {@link #sigmaIv} returns decimals. A product
 * that is not in the table has no calibrated band: the research raises, and so
 * does this.</p>
 */
public final class IvPrior {
    private static final String RESOURCE = "/panel/iv_prior.csv";

    private final Map<String, Double> sigmaPoints;

    IvPrior(Map<String, Double> sigmaPoints) {
        this.sigmaPoints = Map.copyOf(sigmaPoints);
    }

    /** The table shipped with the runtime. */
    public static IvPrior bundled() {
        try (InputStream in = IvPrior.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("missing resource " + RESOURCE);
            return parse(in);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static IvPrior parse(InputStream in) throws IOException {
        Map<String, Double> table = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (header) {
                    header = false;
                    continue;
                }
                String[] cells = line.split(",");
                table.put(cells[0].trim().toLowerCase(Locale.ROOT), Double.parseDouble(cells[1].trim()));
            }
        }
        return new IvPrior(table);
    }

    /** True when the table has a usable value for {@code product}. */
    public boolean has(String product) {
        Double value = sigmaPoints.get(product.toLowerCase(Locale.ROOT));
        return value != null && Double.isFinite(value) && value > 0;
    }

    /** The product's sigma in decimals; throws when the table has none, as the research does. */
    public double sigmaIv(String product) {
        String key = product.toLowerCase(Locale.ROOT);
        Double value = sigmaPoints.get(key);
        if (value == null) throw new IllegalArgumentException("no IV prior for product " + key);
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("invalid IV prior for product " + key + ": " + value);
        }
        return value / 100.0;
    }
}
