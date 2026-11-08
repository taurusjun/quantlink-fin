package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AccountRiskLimitMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/account-risk-limits")
public class AccountRiskLimitController {
    private final AccountRiskLimitMapper mapper;

    public AccountRiskLimitController(AccountRiskLimitMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return mapper.listAll();
    }

    @GetMapping("/{accountId}")
    public Map<String, Object> get(@PathVariable String accountId) {
        Map<String, Object> row = mapper.find(accountId);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return row;
    }

    @PutMapping("/{accountId}")
    public Map<String, Object> put(@PathVariable String accountId,
                                   @RequestBody Map<String, Object> body) {
        if (mapper.countAccount(accountId) == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "unknown account: " + accountId);
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("accountId", accountId);
        row.put("maxOpenOrders", integer(body, "max_open_orders", "maxOpenOrders"));
        row.put("maxTradedQty", integer(body, "max_traded_qty", "maxTradedQty"));
        row.put("maxGrossPosition", integer(body, "max_gross_position", "maxGrossPosition"));
        row.put("maxNotional", number(body, "max_notional", "maxNotional"));
        row.put("maxDailyLoss", number(body, "max_daily_loss", "maxDailyLoss"));
        mapper.upsert(row);
        return Map.of("updated", true);
    }

    private static int integer(Map<String, Object> body, String... keys) {
        return (int) number(body, keys);
    }

    private static double number(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value instanceof Number n) return n.doubleValue();
            if (value != null) {
                try { return Double.parseDouble(String.valueOf(value)); } catch (Exception ignored) { }
            }
        }
        return 0;
    }
}
