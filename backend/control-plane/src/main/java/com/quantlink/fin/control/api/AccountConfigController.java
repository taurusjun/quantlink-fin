package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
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

    private final JdbcTemplate jdbc;

    public AccountConfigController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return jdbc.queryForList("""
            SELECT a.id, a.name, a.broker, a.venue_id, v.name AS venue_name,
                   a.investor_id, a.broker_id, a.account_type, a.active,
                   a.balance, a.available, a.margin, a.status, a.updated_at
            FROM accounts a
            LEFT JOIN venue_configs v ON v.id = a.venue_id
            WHERE a.account_type = 'TRADING'
            ORDER BY a.id
            """);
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
            Integer venue = jdbc.queryForObject(
                "SELECT count(*) FROM venue_configs WHERE id = ?", Integer.class, request.venueId());
            if (venue == null || venue == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "unknown venue: " + request.venueId());
            }
        }
        jdbc.update("""
            INSERT INTO accounts
                (id, name, broker, balance, available, margin, account_type,
                 venue_id, investor_id, broker_id, active, status, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (id) DO UPDATE SET
                name = EXCLUDED.name, broker = EXCLUDED.broker,
                balance = EXCLUDED.balance, available = EXCLUDED.available,
                margin = EXCLUDED.margin, account_type = EXCLUDED.account_type,
                venue_id = EXCLUDED.venue_id, investor_id = EXCLUDED.investor_id,
                broker_id = EXCLUDED.broker_id, active = EXCLUDED.active,
                status = EXCLUDED.status, updated_at = now()
            """, request.id(), request.name(),
            request.broker() == null ? "SIM" : request.broker(),
            request.balance() == null ? 0 : request.balance(),
            request.available() == null ? 0 : request.available(),
            request.margin() == null ? 0 : request.margin(),
            request.accountType() == null ? "TRADING" : request.accountType(),
            request.venueId(), request.investorId() == null ? "" : request.investorId(),
            request.brokerId() == null ? "" : request.brokerId(),
            request.active() == null || request.active(),
            request.active() != null && request.active() ? "ACTIVE" : "DISABLED");
        jdbc.update("""
            INSERT INTO audit_log (actor, action, target, payload_json)
            VALUES (?, 'ACCOUNT_CONFIG', ?, '{}'::jsonb)
            """, principal == null ? "system" : principal.getName(), request.id());
        return Map.of("id", request.id(), "saved", true);
    }
}
