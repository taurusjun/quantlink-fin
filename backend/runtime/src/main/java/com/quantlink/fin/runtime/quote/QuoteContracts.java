package com.quantlink.fin.runtime.quote;

import com.quantlink.fin.runtime.panel.OptionQuote;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The contracts of option chains as the quote cache lists them, for a process that
 * subscribes to the quote service on its own (the vol_reversion strategy and the
 * simulated venue on a host without a CTP adapter).
 *
 * <p>A chain is named by its futures contract ({@code ag2702}); its contracts are
 * that futures and every option of the same month, in any of the exchanges'
 * spellings ({@code ag2702C11000}, {@code i2511-C-620}).</p>
 */
public final class QuoteContracts {
    private static final Pattern OPTION = Pattern.compile("^([A-Za-z]+\\d{3,4})-?([CPcp])-?(\\d+(?:\\.\\d+)?)$");

    /** One option contract as its id spells it. */
    public record Option(String id, String underlying, boolean call, double strike) {
    }

    private QuoteContracts() {
    }

    /**
     * Every contract of {@code underlyings}, futures first, with its cached quote (null when
     * the cache has no usable state of it yet, e.g. before the first quote of the day). A
     * chain whose futures the cache does not list is an error: subscribing to nothing would
     * leave the caller silently without quotes.
     */
    public static Map<String, OptionQuote> discover(RedisSnapshotClient redis, List<String> underlyings) throws IOException {
        List<String> ids = new ArrayList<>();
        for (String underlying : underlyings) {
            List<String> chain = new ArrayList<>();
            for (String key : redis.keys(underlying + "*")) {
                if (belongs(key, underlying)) chain.add(key);
            }
            if (!chain.contains(underlying)) {
                throw new IllegalStateException("the quote cache lists no futures " + underlying);
            }
            chain.remove(underlying);
            chain.sort(null);
            ids.add(underlying);
            ids.addAll(chain);
        }
        RedisSnapshotClient.Snapshot snapshot = redis.mget(ids);
        Map<String, OptionQuote> out = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            String record = snapshot.values().get(i);
            out.put(ids.get(i), record == null ? null : RedisRecordParser.parse(ids.get(i), record).quote());
        }
        return out;
    }

    /** The option {@code id} names, or null when it is not an option id. */
    public static Option option(String id) {
        Matcher option = OPTION.matcher(id);
        if (!option.matches()) return null;
        return new Option(id, option.group(1), Character.toUpperCase(option.group(2).charAt(0)) == 'C',
            Double.parseDouble(option.group(3)));
    }

    /** True for the futures {@code underlying} itself and its options; {@code ag27021} is neither. */
    static boolean belongs(String id, String underlying) {
        if (id.equals(underlying)) return true;
        Matcher option = OPTION.matcher(id);
        return option.matches() && option.group(1).equals(underlying);
    }
}
