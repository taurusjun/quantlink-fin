package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {
    private final AeronOrderMapper orders;

    public LedgerController(AeronOrderMapper orders) {
        this.orders = orders;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam String accountId,
                                          @RequestParam(defaultValue = "200") int limit) {
        return orders.listLedger(accountId, Math.max(1, Math.min(1000, limit)));
    }
}
