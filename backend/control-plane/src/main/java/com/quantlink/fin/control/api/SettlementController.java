package com.quantlink.fin.control.api;

import com.quantlink.fin.control.ledger.SettlementService;
import com.quantlink.fin.control.config.ApprovalGuard;
import com.quantlink.fin.control.mapper.AuditMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/settlements")
public class SettlementController {
    private final SettlementService settlements;
    private final AuditMapper auditMapper;
    private final ApprovalGuard approvalGuard;

    public SettlementController(SettlementService settlements, AuditMapper auditMapper,
                                ApprovalGuard approvalGuard) {
        this.settlements = settlements;
        this.auditMapper = auditMapper;
        this.approvalGuard = approvalGuard;
    }

    public record Request(int tradingDay, Map<String, Double> prices) {
    }

    @PostMapping("/run")
    public SettlementService.Result run(@RequestParam String accountId,
                                        @RequestBody Request request,
                                        java.security.Principal principal,
                                        jakarta.servlet.http.HttpServletRequest http) {
        approvalGuard.require("SETTLEMENT", accountId, http,
            principal == null ? "system" : principal.getName());
        if (request.prices() == null || request.prices().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "settlement prices are required");
        }
        try {
            SettlementService.Result result = settlements.settle(
                accountId, request.tradingDay(), request.prices());
            auditMapper.insert(principal == null ? "system" : principal.getName(),
                "DAILY_SETTLEMENT", accountId,
                "{\"tradingDay\":" + request.tradingDay()
                    + ",\"totalPnl\":" + result.totalPnl()
                    + ",\"margin\":" + result.margin() + "}");
            return result;
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        }
    }
}
