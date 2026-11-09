package com.quantlink.fin.control.market;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/market")
public class MarketDataController {
    public record TickRequest(
        String instrumentId,
        double lastPrice,
        double bidPrice,
        double askPrice,
        int bidQty,
        int askQty,
        String source,
        String counterpartyId,
        String exchange,
        double[] bidPrices,
        int[] bidQtys,
        double[] askPrices,
        int[] askQtys
    ) {
    }

    private final MarketDataService marketData;

    public MarketDataController(MarketDataService marketData) {
        this.marketData = marketData;
    }

    @GetMapping("/ticks")
    public List<MarketDataService.Tick> ticks() {
        return marketData.snapshot();
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("sessions", marketData.sessions(), "instruments", marketData.snapshot().size());
    }

    @PostMapping("/ticks")
    public Map<String, Object> tick(@RequestBody TickRequest request) {
        MarketDataService.Tick tick = new MarketDataService.Tick(
            request.instrumentId(), request.lastPrice(), request.bidPrice(), request.askPrice(),
            request.bidQty(), request.askQty(), Instant.now().toEpochMilli(),
            request.source() == null ? "external" : request.source(),
            0.0, request.bidPrices(), request.bidQtys(),
            request.askPrices(), request.askQtys());
        marketData.accept(tick, request.counterpartyId(), request.exchange());
        return Map.of("accepted", true);
    }
}
