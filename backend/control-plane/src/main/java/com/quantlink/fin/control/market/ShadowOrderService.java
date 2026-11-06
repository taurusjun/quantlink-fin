package com.quantlink.fin.control.market;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class ShadowOrderService {
    private final JdbcTemplate jdbc;

    public ShadowOrderService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(String strategyId, String instrumentId, String side, double price,
                       int qty, String signal) {
        jdbc.update("""
            INSERT INTO shadow_orders (strategy_id, instrument_id, side, price, qty, signal, status)
            VALUES (?, ?, ?, ?, ?, ?, 'SHADOW_RECORDED')
            """, strategyId, instrumentId, side, price, qty, signal);
    }

    public List<Map<String, Object>> recent(int limit) {
        return jdbc.queryForList("""
            SELECT id, strategy_id, instrument_id, side, price, qty, signal, status, created_at
            FROM shadow_orders ORDER BY id DESC LIMIT ?
            """, Math.max(1, Math.min(limit, 200)));
    }
}
