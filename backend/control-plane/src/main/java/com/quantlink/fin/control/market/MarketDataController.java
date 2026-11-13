package com.quantlink.fin.control.market;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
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

    @GetMapping("/ticks/all")
    public List<MarketDataService.Tick> allTicks() {
        return marketData.allTicks();
    }

    @GetMapping("/ticks")
    public MarketDataService.Tick tick(@RequestParam String counterpartyId,
                                       @RequestParam String exchange,
                                       @RequestParam String instrumentId) {
        // Scoped read: callers must name the venue and exchange. There is no
        // global instrument tick because the same symbol may trade on several
        // venues at different prices.
        MarketDataService.Tick tick = marketData.tick(counterpartyId, exchange, instrumentId);
        if (tick == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND, "scoped tick not found");
        }
        return tick;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("sessions", marketData.sessions(),
            "instruments", marketData.scopedInstrumentCount());
    }

    @PostMapping("/ticks")
    public Map<String, Object> tick(@RequestBody TickRequest request) {
        if (request.counterpartyId() == null || request.counterpartyId().isBlank()
            || request.exchange() == null || request.exchange().isBlank()) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                "counterpartyId and exchange are required");
        }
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
