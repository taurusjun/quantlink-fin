package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.OrderIdBlockMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Allocates disjoint client-order-id ranges to runners. Allocation happens at
 * startup, never in the strategy tick/order hot path.
 */
@RestController
@RequestMapping("/api/v1/orders")
public class OrderIdController {
    private static final long MAX_BLOCK = 10_000_000L;

    private final OrderIdBlockMapper mapper;

    public OrderIdController(OrderIdBlockMapper mapper) {
        this.mapper = mapper;
    }

    @PostMapping("/client-id-block")
    public Map<String, Object> allocate(
        @RequestParam(defaultValue = "1000000") long size) {
        if (size <= 0 || size > MAX_BLOCK) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "block size must be between 1 and " + MAX_BLOCK);
        }
        Long base = mapper.allocate(size);
        if (base == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "client order id allocator is not initialized");
        }
        return Map.of("base", base, "size", size);
    }
}
