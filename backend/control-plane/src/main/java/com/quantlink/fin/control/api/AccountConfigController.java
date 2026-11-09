package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AccountConfigMapper;
import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/accounts/config")
public class AccountConfigController {
    public record AccountRequest(
        String id,
        String name,
        String broker,
        String venueId,
        String investorId,
        String brokerId,
        String accountType,
        Boolean active,
        Double balance,
        Double available,
        Double margin
    ) {
    }

    private static final String[] ACCOUNT_COLUMNS = {
        "id", "name", "broker", "venue_id", "venue_name", "investor_id",
        "broker_id", "account_type", "active", "balance", "available",
        "margin", "status", "updated_at"
    };

    private final AccountConfigMapper mapper;
    private final AuditMapper auditMapper;
    private final StrategyCenterMapper strategyCenter;

    public AccountConfigController(AccountConfigMapper mapper, AuditMapper auditMapper,
                                   StrategyCenterMapper strategyCenter) {
        this.mapper = mapper;
        this.auditMapper = auditMapper;
        this.strategyCenter = strategyCenter;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return withResponseColumns(mapper.listTradingAccounts(), ACCOUNT_COLUMNS);
    }

    @PostMapping
    public Map<String, Object> upsert(@RequestBody AccountRequest request, Principal principal) {
        if (request.id() == null || request.id().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "account id is required");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "account name is required");
        }
        if (request.venueId() != null && !request.venueId().isBlank()) {
            Integer venue = mapper.countVenue(request.venueId());
            if (venue == null || venue == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "unknown venue: " + request.venueId());
            }
        }
        Map<String, Object> existing = mapper.findAccount(request.id());
        Double balance = existing == null ? request.balance() : number(existing.get("balance"));
        Double available = existing == null ? request.available() : number(existing.get("available"));
        Double margin = existing == null ? request.margin() : number(existing.get("margin"));
        mapper.upsertAccount(
            request.id(), request.name(),
            request.broker() == null ? "SIM" : request.broker(),
            balance == null ? 0 : balance,
            available == null ? 0 : available,
            margin == null ? 0 : margin,
            request.accountType() == null ? "TRADING" : request.accountType(),
            request.venueId(), request.investorId() == null ? "" : request.investorId(),
            request.brokerId() == null ? "" : request.brokerId(),
            request.active() == null || request.active(),
            request.active() != null && request.active() ? "ACTIVE" : "DISABLED");
        strategyCenter.insertBookForAccount(java.util.UUID.randomUUID().toString(),
            "MANUAL", request.id(), "MANUAL-" + request.id());
        strategyCenter.insertBookForAccount(java.util.UUID.randomUUID().toString(),
            "UNASSIGNED", request.id(), "UNASSIGNED-" + request.id());
        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "ACCOUNT_CONFIG", request.id(), "{}");
        return Map.of("id", request.id(), "saved", true);
    }

    /**
     * MyBatis omits columns whose value is NULL from Map results, while the previous
     * JDBC row mapping included them. Rebuild each row with the complete column set so
     * the JSON shape stays identical.
     */
    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static List<Map<String, Object>> withResponseColumns(List<Map<String, Object>> rows,
                                                                 String... columns) {
        return rows.stream().map(row -> {
            Map<String, Object> ordered = new LinkedHashMap<>();
            for (String column : columns) {
                ordered.put(column, row.get(column));
            }
            return ordered;
        }).toList();
    }
}
