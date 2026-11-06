package com.quantlink.fin.control.market;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategies")
public class ShadowOrderController {
    private final ShadowOrderService orders;

    public ShadowOrderController(ShadowOrderService orders) {
        this.orders = orders;
    }

    @GetMapping("/shadow-orders")
    public List<Map<String, Object>> recent(@RequestParam(defaultValue = "20") int limit) {
        return orders.recent(limit);
    }
}
