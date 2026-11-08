package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/aeron/consumer-positions")
public class AeronConsumerPositionController {
    private final AeronOrderMapper orders;

    public AeronConsumerPositionController(AeronOrderMapper orders) {
        this.orders = orders;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return orders.listConsumerPositions();
    }
}
