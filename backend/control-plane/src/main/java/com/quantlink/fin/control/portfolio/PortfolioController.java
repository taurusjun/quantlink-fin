package com.quantlink.fin.control.portfolio;

import com.quantlink.fin.control.market.MarketDataService;
import com.quantlink.fin.runtime.option.OptionPricing;
import org.springframework.jdbc.core.JdbcTemplate;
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
        double lastPrice,
        double multiplier,
        double pnl,
        double delta,
        double gamma,
        double vega,
        double theta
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
        List<PositionView> positions
    ) {
    }

    private final JdbcTemplate jdbc;
    private final MarketDataService marketData;

    public PortfolioController(JdbcTemplate jdbc, MarketDataService marketData) {
        this.jdbc = jdbc;
        this.marketData = marketData;
    }

    @GetMapping("/live")
    public PortfolioView live() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT p.account_id, p.instrument_id, p.long_qty, p.short_qty, p.avg_price,
                   i.instrument_type, i.multiplier, i.strike, i.expiry, i.call_put, i.underlying_id
            FROM positions p
            LEFT JOIN instruments i ON i.id = p.instrument_id
            ORDER BY p.instrument_id
            """);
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
            double last = tick == null ? avg : tick.lastPrice();
            double delta;
            double gamma = 0;
            double vega = 0;
            double theta = 0;
            if ("OPTION".equals(type)) {
                double strike = row.get("strike") == null ? 0 : ((Number) row.get("strike")).doubleValue();
                int expiry = row.get("expiry") == null ? 0 : ((Number) row.get("expiry")).intValue();
                boolean call = "C".equals(String.valueOf(row.get("call_put")));
                double years = yearsToExpiry(expiry);
                double forward = underlying == null ? avg : underlying.lastPrice();
                double iv = 0.18;
                if (tick == null || tick.lastPrice() <= 0) {
                    last = OptionPricing.price(forward, strike, years, 0.02, iv, call);
                }
                OptionPricing.Greeks greeks = OptionPricing.greeks(forward, strike, years, 0.02, iv, call);
                delta = net * multiplier * greeks.delta();
                gamma = net * multiplier * greeks.gamma();
                vega = net * multiplier * greeks.vega();
                theta = net * multiplier * greeks.theta();
            } else {
                delta = net * multiplier;
            }
            double pnl = (last - avg) * net * multiplier;
            totalPnl += pnl;
            totalMargin += Math.abs(net) * last * multiplier * 0.10;
            totalDelta += delta;
            totalGamma += gamma;
            totalVega += vega;
            totalTheta += theta;
            positions.add(new PositionView(
                String.valueOf(row.get("account_id")), instrumentId, type, net, avg, last,
                multiplier, pnl, delta, gamma, vega, theta));
        }
        Map<String, Object> accounts = jdbc.queryForMap("""
            SELECT COALESCE(SUM(balance), 1000000) AS balance,
                   COALESCE(SUM(available), 1000000) AS available
            FROM accounts WHERE active = TRUE AND account_type = 'TRADING'
            """);
        double cash = ((Number) accounts.get("balance")).doubleValue();
        double accountAvailable = ((Number) accounts.get("available")).doubleValue();
        double balance = cash + totalPnl;
        double available = Math.max(0, accountAvailable - totalMargin);
        return new PortfolioView(balance, available, totalMargin, totalPnl,
            totalDelta, totalGamma, totalVega, totalTheta,
            marketData.snapshot().isEmpty() ? "STATIC" : "LIVE", positions);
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
