package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sbe.IndicatorValueEncoder;
import com.quantlink.fin.sbe.MessageHeaderEncoder;
import io.aeron.Aeron;
import io.aeron.Publication;
import org.agrona.concurrent.UnsafeBuffer;

import com.quantlink.fin.runner.db.IndicatorDefMapper;
import com.quantlink.fin.runner.db.RunnerDatabase;
import com.quantlink.fin.runtime.option.OptionPricing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * P1-03 (option A): the Agent owns strategy indicators.
 *
 * <p>The runner loads the enabled EMA/SPREAD definitions for the instruments it
 * trades and publishes values on the indicator stream. The management plane
 * only stores and forwards them; it no longer computes them from ticks.</p>
 */
public final class IndicatorPublisher implements AutoCloseable {
    private static final int BUFFER_SIZE = 4096;
    private static final double EMA_FAST_ALPHA = 2.0 / 13.0;
    private static final double EMA_SLOW_ALPHA = 2.0 / 51.0;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** Same instrument convention the control plane used: au2612C920. */
    private static final Pattern OPTION = Pattern.compile("^au(\\d{4})([CP])([0-9.]+)$");
    private static final long OPTION_QUOTE_TTL_MS = 5_000;

    private record Definition(String id, String type, String symbol) {
    }

    private final Aeron aeron;
    private final Publication publication;
    private final UnsafeBuffer buffer = new UnsafeBuffer(new byte[BUFFER_SIZE]);
    private final String strategyId;
    private final List<Definition> definitions = new ArrayList<>();
    private final Map<String, double[]> ema = new LinkedHashMap<>();
    private final Map<String, double[]> spread = new LinkedHashMap<>();
    private final Map<String, Double> tickSizes = new LinkedHashMap<>();
    /** All holders are mutable so a tick never allocates. */
    private final Map<String, double[]> underlyingPrices = new LinkedHashMap<>();
    private final Map<String, OptionState> optionQuotes = new LinkedHashMap<>();
    private final Map<String, OptionRef> optionIds = new LinkedHashMap<>();
    private final Map<Integer, double[]> yearsCache = new LinkedHashMap<>();

    /** Parsed once per instrument so a tick never allocates a Matcher. */
    private static final class OptionRef {
        String underlying;
        int expiry;
        boolean call;
        double strike;
    }

    private static final class OptionState {
        double iv;
        double strike;
        boolean call;
        int expiry;
        long atMillis;
    }

    public IndicatorPublisher(String aeronDir, String strategyId) {
        Aeron.Context context = new Aeron.Context();
        if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
        this.aeron = Aeron.connect(context);
        this.publication = aeron.addPublication(AeronStreams.CHANNEL, AeronStreams.INDICATOR);
        this.strategyId = strategyId;
        loadDefinitions();
    }

    private void loadDefinitions() {
        try {
            List<Map<String, Object>> rows = RunnerDatabase.withMapper(
                IndicatorDefMapper.class, IndicatorDefMapper::enabledEmaSpread);
            for (Map<String, Object> row : rows) {
                definitions.add(new Definition(String.valueOf(row.get("id")),
                    String.valueOf(row.get("indicator_type")),
                    String.valueOf(row.get("symbol"))));
            }
        } catch (Exception ignored) {
            // No definitions or no DB: the runner simply publishes nothing.
        }
    }

    public void tickSize(String instrumentId, double tickSize) {
        if (tickSize > 0) tickSizes.put(instrumentId, tickSize);
    }

    /** Called from the strategy loop for every scoped tick. */
    public void onTick(String instrumentId, double bid, double ask, double last) {
        double price = last > 0 ? last : (bid + ask) / 2;
        if (price <= 0) return;
        OptionRef option = optionIds.get(instrumentId);
        if (option == null) {
            option = parseOption(instrumentId);
            optionIds.put(instrumentId, option);
        }
        if (option != null) {
            onOptionTick(instrumentId, option, price);
        } else {
            double[] spot = underlyingPrices.get(instrumentId);
            if (spot == null) {
                underlyingPrices.put(instrumentId, new double[]{price});
            } else {
                spot[0] = price;
            }
        }
        double[] values = ema.computeIfAbsent(instrumentId, ignored -> new double[]{price, price});
        values[0] += EMA_FAST_ALPHA * (price - values[0]);
        values[1] += EMA_SLOW_ALPHA * (price - values[1]);
        if (bid > 0 && ask > 0) {
            double tickSize = tickSizes.getOrDefault(instrumentId, 0.0);
            double ticks = tickSize > 0 ? (ask - bid) / tickSize : (ask - bid);
            double[] holder = spread.get(instrumentId);
            if (holder == null) {
                spread.put(instrumentId, new double[]{ticks});
            } else {
                holder[0] = ticks;
            }
        }
    }

    private static OptionRef parseOption(String instrumentId) {
        Matcher matcher = OPTION.matcher(instrumentId);
        if (!matcher.matches()) return null;
        OptionRef ref = new OptionRef();
        ref.expiry = Integer.parseInt(matcher.group(1));
        ref.underlying = "au" + matcher.group(1);
        ref.call = "C".equals(matcher.group(2));
        ref.strike = Double.parseDouble(matcher.group(3));
        return ref;
    }

    private void onOptionTick(String instrumentId, OptionRef option, double price) {
        String underlying = option.underlying;
        double[] spot = underlyingPrices.get(underlying);
        if (spot == null || spot[0] <= 0) return;
        int expiry = option.expiry;
        boolean call = option.call;
        double strike = option.strike;
        double years = yearsToExpiry(expiry);
        double iv = OptionPricing.impliedVol(price, spot[0], strike, years, 0.02, call);
        if (!Double.isFinite(iv) || iv <= 0.01 || iv >= 5) return;
        OptionState state = optionQuotes.get(instrumentId);
        if (state == null) {
            state = new OptionState();
            optionQuotes.put(instrumentId, state);
        }
        state.iv = iv;
        state.strike = strike;
        state.call = call;
        state.expiry = expiry;
        state.atMillis = System.currentTimeMillis();
    }

    private double yearsToExpiry(int expiry) {
        LocalDate today = LocalDate.now(ZONE);
        long epochDay = today.toEpochDay();
        double[] cached = yearsCache.get(expiry);
        if (cached != null && (long) cached[1] == epochDay) return cached[0];
        YearMonth yearMonth = OptionPricing.expiryMonth(expiry);
        long days = Math.max(1,
            ChronoUnit.DAYS.between(today, yearMonth.atEndOfMonth()));
        double years = days / 365.0;
        yearsCache.put(expiry, new double[]{years, epochDay});
        return years;
    }

    private Double atmIv(String underlying) {
        double[] spot = underlyingPrices.get(underlying);
        if (spot == null || spot[0] <= 0) return null;
        long now = System.currentTimeMillis();
        double best = Double.MAX_VALUE;
        Double iv = null;
        for (Map.Entry<String, OptionState> entry : optionQuotes.entrySet()) {
            if (!entry.getKey().startsWith(underlying)) continue;
            OptionState quote = entry.getValue();
            if (now - quote.atMillis > OPTION_QUOTE_TTL_MS) continue;
            double distance = Math.abs(quote.strike - spot[0]);
            if (distance < best) {
                best = distance;
                iv = quote.iv;
            }
        }
        return iv == null ? null : iv * 100;
    }

    /** 25Δ risk reversal: needs a quoted call and put both close to 25 delta. */
    private Double riskReversal25(String underlying) {
        double[] spot = underlyingPrices.get(underlying);
        if (spot == null || spot[0] <= 0) return null;
        long now = System.currentTimeMillis();
        Double callIv = null;
        Double putIv = null;
        double callDistance = Double.MAX_VALUE;
        double putDistance = Double.MAX_VALUE;
        for (Map.Entry<String, OptionState> entry : optionQuotes.entrySet()) {
            if (!entry.getKey().startsWith(underlying)) continue;
            OptionState quote = entry.getValue();
            if (now - quote.atMillis > OPTION_QUOTE_TTL_MS) continue;
            double years = yearsToExpiry(quote.expiry);
            OptionPricing.Greeks greeks = OptionPricing.greeks(
                spot[0], quote.strike, years, 0.02, quote.iv, quote.call);
            double delta = greeks.delta();
            if (quote.call && delta > 0) {
                double distance = Math.abs(delta - 0.25);
                if (distance < callDistance) {
                    callDistance = distance;
                    callIv = quote.iv;
                }
            } else if (!quote.call && delta < 0) {
                double distance = Math.abs(delta + 0.25);
                if (distance < putDistance) {
                    putDistance = distance;
                    putIv = quote.iv;
                }
            }
        }
        if (callIv == null || putIv == null
            || callDistance > 0.15 || putDistance > 0.15) {
            return null;
        }
        return (callIv - putIv) * 100;
    }

    /** Publishes the current values; call at most once per second. */
    public void publish(long timestampNanos) {
        if (definitions.isEmpty()) return;
        for (Definition definition : definitions) {
            double value;
            boolean stale;
            if ("EMA".equals(definition.type())) {
                double[] values = ema.get(definition.symbol());
                stale = values == null;
                value = stale ? 0 : values[0] - values[1];
            } else if ("SPREAD".equals(definition.type())) {
                double[] values = spread.get(definition.symbol());
                stale = values == null;
                value = stale ? 0 : values[0];
            } else if ("OPT_ATM_IV".equals(definition.type())) {
                Double iv = atmIv(definition.symbol());
                stale = iv == null;
                value = stale ? 0 : iv;
            } else if ("OPT_25D_RR".equals(definition.type())) {
                Double rr = riskReversal25(definition.symbol());
                stale = rr == null;
                value = stale ? 0 : rr;
            } else {
                continue;
            }
            IndicatorValueEncoder encoder = new IndicatorValueEncoder()
                .wrapAndApplyHeader(buffer, 0, new MessageHeaderEncoder())
                .strategyId(strategyId)
                .indicatorId(definition.id())
                .value(value)
                .timestamp(timestampNanos)
                .stale((short) (stale ? 1 : 0));
            publication.offer(buffer, 0, encoder.encodedLength());
        }
    }

    @Override
    public void close() {
        publication.close();
        aeron.close();
    }
}
