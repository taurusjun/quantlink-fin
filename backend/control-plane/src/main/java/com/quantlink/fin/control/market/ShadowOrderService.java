package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.ShadowOrderMapper;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class ShadowOrderService {
    private final ShadowOrderMapper shadowOrders;

    public ShadowOrderService(ShadowOrderMapper shadowOrders) {
        this.shadowOrders = shadowOrders;
    }

    public void record(String strategyId, String instrumentId, String side, double price,
                       int qty, String signal) {
        shadowOrders.insert(strategyId, instrumentId, side, price, qty, signal);
    }

    public List<Map<String, Object>> recent(int limit) {
        return shadowOrders.recent(Math.max(1, Math.min(limit, 200)));
    }
}
