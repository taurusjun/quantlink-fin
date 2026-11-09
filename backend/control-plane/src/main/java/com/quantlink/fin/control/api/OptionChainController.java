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
 * Real option chain: contract metadata from instruments, prices from live
 * ticks, IV/Greeks calculated from the real mid price. OI/volume are left null
 * unless a venue data source supplies them.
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
        MarketDataService.Tick spotTick = tick(counterpartyId, exchange, underlying);
        double spot = spotTick == null ? 0 : spotTick.lastPrice();
        double years = yearsToExpiry(expiry);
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
            MarketDataService.Tick tick = tick(counterpartyId, exchange, id);
            double bid = tick == null ? 0 : tick.bidPrice();
            double ask = tick == null ? 0 : tick.askPrice();
            double mid = bid > 0 && ask > 0 ? (bid + ask) / 2
                : tick == null ? 0 : tick.lastPrice();
            Double iv = null;
            Double delta = null;
            Double gamma = null;
            Double vega = null;
            if (spot > 0 && mid > 0 && years > 0) {
                double solved = OptionPricing.impliedVol(mid, spot, strike, years, RATE, call);
                if (!Double.isNaN(solved) && solved > 0) {
                    iv = solved;
                    OptionPricing.Greeks greeks = OptionPricing.greeks(
                        spot, strike, years, RATE, solved, call);
                    delta = greeks.delta();
                    gamma = greeks.gamma();
                    vega = greeks.vega();
                }
            }
            Map<String, Object> row = byStrike.computeIfAbsent(strike, ignored -> {
                Map<String, Object> created = new LinkedHashMap<>();
                created.put("strike", strike);
                created.put("callInstrument", "");
                created.put("putInstrument", "");
                created.put("callBid", 0);
                created.put("callAsk", 0);
                created.put("callIV", null);
                created.put("callDelta", null);
                created.put("callGamma", null);
                created.put("callVega", null);
                created.put("callOI", null);
                created.put("callVol", null);
                created.put("putBid", 0);
                created.put("putAsk", 0);
                created.put("putIV", null);
                created.put("putDelta", null);
                created.put("putGamma", null);
                created.put("putVega", null);
                created.put("putOI", null);
                created.put("putVol", null);
                return created;
            });
            String prefix = call ? "call" : "put";
            row.put(prefix + "Instrument", id);
            row.put(prefix + "Bid", bid);
            row.put(prefix + "Ask", ask);
            row.put(prefix + "IV", iv);
            row.put(prefix + "Delta", delta);
            row.put(prefix + "Gamma", gamma);
            row.put(prefix + "Vega", vega);
        }
        return new ArrayList<>(byStrike.values());
    }

    private MarketDataService.Tick tick(String counterpartyId, String exchange, String instrumentId) {
        MarketDataService.Tick scoped = marketData.tick(counterpartyId, exchange, instrumentId);
        return scoped == null ? marketData.tick(instrumentId) : scoped;
    }

    private static double yearsToExpiry(int expiry) {
        int year = expiry / 100;
        int month = expiry % 100;
        if (year < 1990 || month < 1 || month > 12) return 0;
        LocalDate end = YearMonth.of(year, month).atEndOfMonth();
        long days = ChronoUnit.DAYS.between(LocalDate.now(ZONE), end);
        return Math.max(0, days) / 365.0;
    }

    private static int intValue(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
