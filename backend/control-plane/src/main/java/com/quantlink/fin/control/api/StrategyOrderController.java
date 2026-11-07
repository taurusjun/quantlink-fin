package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import com.quantlink.fin.control.market.SimExchangeService;
import com.quantlink.fin.control.market.StrategyOrderService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy/orders")
public class StrategyOrderController {
    private final StrategyOrderService orders;
    private final JdbcTemplate jdbc;
    private final SimExchangeService simExchange;
    private final ManualOrderPublisher publisher;

    public StrategyOrderController(StrategyOrderService orders, JdbcTemplate jdbc,
                                   SimExchangeService simExchange, ManualOrderPublisher publisher) {
        this.orders = orders;
        this.jdbc = jdbc;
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
        return jdbc.queryForList("""
            SELECT client_order_id, instrument_id, side, offset_flag, price, qty, filled_qty,
                   status, venue, created_at
            FROM orders
            WHERE strategy_id = ? AND status IN ('NEW','OPEN','PARTIAL','CANCEL_REQUESTED','SENT')
            ORDER BY client_order_id
            """, strategyId);
    }

    @PostMapping("/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT client_order_id, account_id, instrument_id, venue, status
            FROM orders WHERE client_order_id = ?
            """, id);
        if (rows.isEmpty()) {
            throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.NOT_FOUND, "unknown order: " + id);
        }
        Map<String, Object> order = rows.get(0);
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
        jdbc.update("UPDATE orders SET status = ?, updated_at = now() WHERE client_order_id = ?",
            next, id);
        return Map.of("clientOrderId", id, "status", next, "canceled", canceled);
    }
}
