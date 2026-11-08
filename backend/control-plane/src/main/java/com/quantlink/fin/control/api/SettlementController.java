package com.quantlink.fin.control.api;

import com.quantlink.fin.control.ledger.SettlementService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/settlements")
public class SettlementController {
    private final SettlementService settlements;

    public SettlementController(SettlementService settlements) {
        this.settlements = settlements;
    }

    public record Request(int tradingDay, Map<String, Double> prices) {
    }

    @PostMapping("/run")
    public SettlementService.Result run(@RequestParam String accountId,
                                        @RequestBody Request request) {
        if (request.prices() == null || request.prices().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "settlement prices are required");
        }
        try {
            return settlements.settle(accountId, request.tradingDay(), request.prices());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        }
    }
}
