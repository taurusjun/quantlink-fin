package com.quantlink.fin.control.portfolio;

import com.quantlink.fin.control.mapper.PortfolioMapper;
import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/portfolio")
public class PortfolioController {
    public record PositionView(
        String accountId,
        String instrumentId,
        String type,
        int netQty,
        double avgPrice,
        Double lastPrice,
        double multiplier,
        Double pnl,
        Double delta,
        Double gamma,
        Double vega,
        Double theta,
        boolean stale
    ) {
    }

    public record PortfolioView(
        double balance,
        double available,
        double margin,
        double pnl,
        double delta,
        double gamma,
        double vega,
        double theta,
        String source,
        int snapshotCount,
        int accountCount,
        String snapshotAsOf,
        List<PositionView> positions
    ) {
    }

    private final PortfolioMapper mapper;
    private final MarketDataService marketData;

    public PortfolioController(PortfolioMapper mapper, MarketDataService marketData) {
        this.mapper = mapper;
        this.marketData = marketData;
    }

    @GetMapping("/live")
    public PortfolioView live() {
        List<Map<String, Object>> rows = mapper.listPositionRows();
        List<PositionView> positions = new ArrayList<>();
        double totalPnl = 0;
        double totalMargin = 0;
        double totalDelta = 0;
        double totalGamma = 0;
        double totalVega = 0;
        double totalTheta = 0;
        for (Map<String, Object> row : rows) {
            String instrumentId = String.valueOf(row.get("instrument_id"));
            int longQty = ((Number) row.get("long_qty")).intValue();
            int shortQty = ((Number) row.get("short_qty")).intValue();
            int net = longQty - shortQty;
            double avg = ((Number) row.get("avg_price")).doubleValue();
            double multiplier = row.get("multiplier") == null ? 1
                : ((Number) row.get("multiplier")).doubleValue();
            String type = row.get("instrument_type") == null ? "FUTURE"
                : String.valueOf(row.get("instrument_type"));
            MarketDataService.Tick tick = marketData.tick(instrumentId);
            String underlyingId = row.get("underlying_id") == null ? null
                : String.valueOf(row.get("underlying_id"));
            MarketDataService.Tick underlying = underlyingId == null ? null : marketData.tick(underlyingId);
            boolean hasTick = tick != null && tick.lastPrice() > 0;
            double last = hasTick ? tick.lastPrice() : avg;
            boolean stale = !hasTick;
            Double delta = net * multiplier;
            Double gamma = 0.0;
            Double vega = 0.0;
            Double theta = 0.0;
            if ("OPTION".equals(type)) {
                double strike = row.get("strike") == null ? 0 : ((Number) row.get("strike")).doubleValue();
                int expiry = row.get("expiry") == null ? 0 : ((Number) row.get("expiry")).intValue();
                boolean call = "C".equals(String.valueOf(row.get("call_put")));
                double years = yearsToExpiry(expiry);
                double forward = underlying == null ? 0 : underlying.lastPrice();
                double iv = 0;
                if (hasTick && forward > 0 && strike > 0) {
                    iv = OptionPricing.impliedVol(last, forward, strike, years, 0.02, call);
                }
                if (iv > 0 && forward > 0) {
                    OptionPricing.Greeks greeks = OptionPricing.greeks(
                        forward, strike, years, 0.02, iv, call);
                    delta = net * multiplier * greeks.delta();
                    gamma = net * multiplier * greeks.gamma();
                    vega = net * multiplier * greeks.vega();
                    theta = net * multiplier * greeks.theta();
                } else {
                    delta = null;
                    gamma = null;
                    vega = null;
                    theta = null;
                    stale = true;
                }
            }
            Double pnl = stale ? null : (last - avg) * net * multiplier;
            if (pnl != null) totalPnl += pnl;
            if (delta != null) totalDelta += delta;
            if (gamma != null) totalGamma += gamma;
            if (vega != null) totalVega += vega;
            if (theta != null) totalTheta += theta;
            positions.add(new PositionView(
                String.valueOf(row.get("account_id")), instrumentId, type, net, avg,
                hasTick ? last : null, multiplier, pnl, delta, gamma, vega, theta, stale));
        }
        List<Map<String, Object>> accountSnapshots = mapper.latestAccountSnapshots();
        if (accountSnapshots == null || accountSnapshots.isEmpty()) {
            throw new EmptyResultDataAccessException(1);
        }
        double balance = 0;
        double accountAvailable = 0;
        double accountMargin = 0;
        int snapshotCount = 0;
        String snapshotAsOf = null;
        for (Map<String, Object> account : accountSnapshots) {
            boolean missing = Boolean.TRUE.equals(account.get("missing"));
            if (missing) continue;
            snapshotCount++;
            balance += number(account.get("equity"));
            accountAvailable += number(account.get("available"));
            accountMargin += number(account.get("margin"));
            String asOf = account.get("as_of") == null ? null : String.valueOf(account.get("as_of"));
            if (asOf != null && (snapshotAsOf == null || asOf.compareTo(snapshotAsOf) > 0)) {
                snapshotAsOf = asOf;
            }
        }
        // Do not fall back to accounts.balance: a stale static balance is not
        // an account snapshot. Missing accounts are explicit coverage gaps.
        String source = marketData.snapshot().isEmpty()
            ? "STATIC"
            : snapshotCount < accountSnapshots.size() ? "PARTIAL" : "LIVE";
        return new PortfolioView(balance, accountAvailable, accountMargin, totalPnl,
            totalDelta, totalGamma, totalVega, totalTheta, source,
            snapshotCount, accountSnapshots.size(), snapshotAsOf, positions);
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static double yearsToExpiry(int expiry) {
        if (expiry <= 0) {
            return 0.1;
        }
        YearMonth yearMonth = YearMonth.of(expiry / 100, expiry % 100);
        long days = Math.max(1, ChronoUnit.DAYS.between(LocalDate.now(), yearMonth.atEndOfMonth()));
        return days / 365.0;
    }
}
