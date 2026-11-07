package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
import com.quantlink.fin.control.market.SimExchangeService;
import com.quantlink.fin.control.market.StrategyOrderService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy/orders")
public class StrategyOrderController {
    private final StrategyOrderService orders;
    private final StrategyOrderMapper mapper;
    private final SimExchangeService simExchange;
    private final ManualOrderPublisher publisher;

    public StrategyOrderController(StrategyOrderService orders, StrategyOrderMapper mapper,
                                   SimExchangeService simExchange, ManualOrderPublisher publisher) {
        this.orders = orders;
        this.mapper = mapper;
        this.simExchange = simExchange;
        this.publisher = publisher;
    }

    @PostMapping
    public Map<String, Object> submit(@RequestBody StrategyOrderService.Request request,
                                      Principal principal) {
        return orders.submit(request, principal);
    }

    @GetMapping("/open")
    public List<Map<String, Object>> open(@RequestParam String strategyId) {
        return mapper.listOpenOrders(strategyId);
    }

    @PostMapping("/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable long id) {
        Map<String, Object> order = mapper.findOrder(id);
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown order: " + id);
        }
        String status = String.valueOf(order.get("status"));
        if (List.of("FILLED", "CANCELED", "REJECTED", "SEND_FAILED").contains(status)) {
            return Map.of("clientOrderId", id, "status", status, "canceled", false);
        }
        String venue = String.valueOf(order.get("venue"));
        boolean sim = "SIM".equals(venue) || "SIMLOCAL".equals(venue);
        boolean canceled;
        if (sim) {
            simExchange.cancel(String.valueOf(order.get("account_id")), id);
            canceled = true;
        } else {
            canceled = publisher.publishCancel(id, String.valueOf(order.get("account_id")),
                String.valueOf(order.get("instrument_id"))).published();
        }
        String next = sim ? "CANCELED" : canceled ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
        mapper.updateOrderStatus(id, next, null);
        return Map.of("clientOrderId", id, "status", next, "canceled", canceled);
    }
}
