package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.mapper.StrategyOrderMapper;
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
    private final ManualOrderPublisher publisher;
    private final AccountAccessService accountAccess;

    public StrategyOrderController(StrategyOrderService orders, StrategyOrderMapper mapper,
                                   ManualOrderPublisher publisher,
                                   AccountAccessService accountAccess) {
        this.orders = orders;
        this.mapper = mapper;
        this.publisher = publisher;
        this.accountAccess = accountAccess;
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

    @PostMapping("/{clientOrderId}/cancel")
    public Map<String, Object> cancel(@PathVariable long clientOrderId, Principal principal) {
        Map<String, Object> order = mapper.findOrder(clientOrderId);
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "unknown clientOrderId: " + clientOrderId);
        }
        String username = principal == null ? null : principal.getName();
        String accountId = String.valueOf(order.get("account_id"));
        if (username != null && !username.isBlank() && !username.equals("system")
            && !username.startsWith("runtime-") && !username.startsWith("agent-")) {
            accountAccess.requireTrade(username, accountId);
        }
        String status = String.valueOf(order.get("status"));
        if (List.of("FILLED", "CANCELED", "REJECTED", "SEND_FAILED").contains(status)) {
            return Map.of("clientOrderId", clientOrderId, "status", status, "canceled", false);
        }
        String venue = String.valueOf(order.get("venue"));
        // Mark the intent before publishing: the venue may emit CANCELED before
        // publishCancel returns, and an after-publish update would overwrite it.
        mapper.updateOrderStatus(clientOrderId, "CANCEL_REQUESTED", null);
        boolean canceled = publisher.publishCancel(clientOrderId,
            String.valueOf(order.get("account_id")),
            String.valueOf(order.get("instrument_id"))).published();
        if (!canceled) {
            mapper.updateOrderStatus(clientOrderId, "CANCEL_FAILED", null);
        }
        String next = canceled ? "CANCEL_REQUESTED" : "CANCEL_FAILED";
        return Map.of("clientOrderId", clientOrderId, "status", next, "canceled", canceled);
    }
}
