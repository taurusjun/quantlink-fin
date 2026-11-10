package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.ApiMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Real option chain: contract metadata from instruments, prices from scoped
 * live ticks, IV/Greeks calculated from the real mid price. OI/volume come
 * from the venue tick. There is deliberately no global-instrument fallback:
 * the same contract on another counterparty is not this chain's quote.
 */
@RestController
@RequestMapping("/api/v1/option-chain")
public class OptionChainController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final double RATE = 0.02;

    private final ApiMapper mapper;
    private final MarketDataService marketData;

    public OptionChainController(ApiMapper mapper, MarketDataService marketData) {
        this.mapper = mapper;
        this.marketData = marketData;
    }

    @GetMapping
    public List<Map<String, Object>> chain(@RequestParam String underlying,
                                           @RequestParam int expiry,
                                           @RequestParam(required = false) String counterpartyId,
                                           @RequestParam(required = false) String exchange) {
        MarketDataService.Tick spotTick = marketData.tick(counterpartyId, exchange, underlying);
        double spot = spotTick == null ? 0 : spotTick.lastPrice();
        double years = yearsToExpiry(expiry);
        long daysToExpiry = daysToExpiry(expiry);
        long now = System.currentTimeMillis();
        Map<Double, Map<String, Object>> byStrike = new TreeMap<>();
        for (Map<String, Object> instrument : mapper.listInstruments()) {
            if (!"OPTION".equals(String.valueOf(instrument.get("instrument_type")))
                || !underlying.equals(String.valueOf(instrument.get("underlying_id")))
                || intValue(instrument.get("expiry")) != expiry
                || instrument.get("strike") == null || instrument.get("call_put") == null) {
                continue;
            }
            double strike = ((Number) instrument.get("strike")).doubleValue();
            boolean call = String.valueOf(instrument.get("call_put")).toUpperCase().startsWith("C");
            String id = String.valueOf(instrument.get("id"));
            MarketDataService.Tick tick = marketData.tick(counterpartyId, exchange, id);
            double bid = tick == null ? 0 : tick.bidPrice();
            double ask = tick == null ? 0 : tick.askPrice();
            double mid = bid > 0 && ask > 0 ? (bid + ask) / 2
                : tick == null ? 0 : tick.lastPrice();
            Double iv = null;
            Double delta = null;
            Double gamma = null;
            Double vega = null;
            Double theta = null;
            if (spot > 0 && mid > 0 && years > 0) {
                double solved = OptionPricing.impliedVol(mid, spot, strike, years, RATE, call);
                if (!Double.isNaN(solved) && solved > 0) {
                    iv = solved;
                    OptionPricing.Greeks greeks = OptionPricing.greeks(
                        spot, strike, years, RATE, solved, call);
                    delta = greeks.delta();
                    gamma = greeks.gamma();
                    vega = greeks.vega();
                    theta = greeks.theta();
                }
            }
            Map<String, Object> row = byStrike.computeIfAbsent(strike, ignored -> {
                Map<String, Object> created = new LinkedHashMap<>();
                created.put("strike", strike);
                created.put("expiryDate", OptionPricing.expiryMonth(expiry)
                    .atEndOfMonth().toString());
                created.put("daysToExpiry", daysToExpiry);
                created.put("callInstrument", "");
                created.put("putInstrument", "");
                created.put("callBid", null);
                created.put("callAsk", null);
                created.put("callIV", null);
                created.put("callDelta", null);
                created.put("callGamma", null);
                created.put("callVega", null);
                created.put("callTheta", null);
                created.put("callOI", null);
                created.put("callVol", null);
                created.put("callAgeMs", null);
                created.put("callTheoretical", null);
                created.put("putBid", null);
                created.put("putAsk", null);
                created.put("putIV", null);
                created.put("putDelta", null);
                created.put("putGamma", null);
                created.put("putVega", null);
                created.put("putTheta", null);
                created.put("putOI", null);
                created.put("putVol", null);
                created.put("putAgeMs", null);
                created.put("putTheoretical", null);
                return created;
            });
            String prefix = call ? "call" : "put";
            row.put(prefix + "Instrument", id);
            row.put(prefix + "Bid", tick == null ? null : bid);
            row.put(prefix + "Ask", tick == null ? null : ask);
            row.put(prefix + "IV", iv);
            row.put(prefix + "Delta", delta);
            row.put(prefix + "Gamma", gamma);
            row.put(prefix + "Vega", vega);
            row.put(prefix + "Theta", theta);
            row.put(prefix + "OI", tick == null ? null : tick.openInterest());
            row.put(prefix + "Vol", tick == null ? null : tick.volume());
            row.put(prefix + "AgeMs", tick == null ? null : Math.max(0, now - tick.timestampMs()));
        }
        double atmIv = atmIv(byStrike, spot);
        if (spot > 0 && years > 0 && atmIv > 0) {
            for (Map<String, Object> row : byStrike.values()) {
                double strike = ((Number) row.get("strike")).doubleValue();
                if (positive(row.get("callIV"))) {
                    row.put("callTheoretical", OptionPricing.price(
                        spot, strike, years, RATE, atmIv, true));
                }
                if (positive(row.get("putIV"))) {
                    row.put("putTheoretical", OptionPricing.price(
                        spot, strike, years, RATE, atmIv, false));
                }
            }
        }
        return new ArrayList<>(byStrike.values());
    }

    private static double atmIv(Map<Double, Map<String, Object>> byStrike, double spot) {
        if (spot <= 0) return 0;
        Map<String, Object> nearest = null;
        double best = Double.MAX_VALUE;
        for (Map.Entry<Double, Map<String, Object>> entry : byStrike.entrySet()) {
            double distance = Math.abs(entry.getKey() - spot);
            if (distance < best) {
                best = distance;
                nearest = entry.getValue();
            }
        }
        if (nearest == null) return 0;
        List<Double> values = new ArrayList<>();
        if (positive(nearest.get("callIV"))) values.add(((Number) nearest.get("callIV")).doubleValue());
        if (positive(nearest.get("putIV"))) values.add(((Number) nearest.get("putIV")).doubleValue());
        return values.isEmpty() ? 0 : values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    private static boolean positive(Object value) {
        return value instanceof Number number && number.doubleValue() > 0;
    }

    private static double yearsToExpiry(int expiry) {
        long days = daysToExpiry(expiry);
        return days / 365.0;
    }

    private static long daysToExpiry(int expiry) {
        YearMonth month;
        try {
            month = OptionPricing.expiryMonth(expiry);
        } catch (IllegalArgumentException ex) {
            return 0;
        }
        LocalDate end = month.atEndOfMonth();
        return Math.max(0, ChronoUnit.DAYS.between(LocalDate.now(ZONE), end));
    }

    private static int intValue(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
