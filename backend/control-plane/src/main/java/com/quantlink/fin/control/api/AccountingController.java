package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import com.quantlink.fin.control.mapper.TradingMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Trader-facing accounting view: account equity, positions, fills, ledger, settlements. */
@RestController
@RequestMapping("/api/v1/accounting")
public class AccountingController {
    private final TradingMapper trading;
    private final AeronOrderMapper orders;

    public AccountingController(TradingMapper trading, AeronOrderMapper orders) {
        this.trading = trading;
        this.orders = orders;
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestParam String accountId,
                                       @RequestParam(defaultValue = "100") int limit) {
        List<Map<String, Object>> accounts = trading.findAccount(accountId);
        if (accounts == null || accounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "unknown account: " + accountId);
        }
        int size = Math.max(1, Math.min(limit, 500));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", accountId);
        out.put("account", accounts.get(0));
        out.put("positions", orders.listPositions(accountId));
        out.put("trades", orders.listTradesByAccount(accountId, size));
        out.put("ledger", orders.listLedger(accountId, size));
        out.put("settlements", orders.listSettlements(accountId, 60));
        return out;
    }
}
