package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.StrategyOrderService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy/orders")
public class StrategyOrderController {
    private final StrategyOrderService orders;

    public StrategyOrderController(StrategyOrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    public Map<String, Object> submit(@RequestBody StrategyOrderService.Request request,
                                      Principal principal) {
        return orders.submit(request, principal);
    }
}
