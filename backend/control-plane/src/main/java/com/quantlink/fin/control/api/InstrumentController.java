package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Map;

/**
 * Metadata management for the instrument enum used by indicators, strategies
 * and manual order forms. Trading pages should select from that table rather
 * than accept arbitrary free-text symbols.
 */
@RestController
@RequestMapping("/api/v1/instruments")
public class InstrumentController {
    public record InstrumentRequest(
        String id,
        String exchange,
        String product,
        String instrumentType,
        String underlyingId,
        Integer expiry,
        Double strike,
        String callPut,
        Integer multiplier,
        Double tickSize,
        Integer lotSize,
        Boolean active
    ) {
    }

    private final JdbcTemplate jdbc;

    public InstrumentController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody InstrumentRequest request) {
        String id = requireId(request.id());
        String type = normalizeType(request.instrumentType());
        try {
            jdbc.update("""
                INSERT INTO instruments
                    (id, exchange, product, instrument_type, underlying_id, expiry, strike,
                     call_put, multiplier, tick_size, lot_size, active)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, value(request.exchange(), "SHFE"), value(request.product(), id),
                type, request.underlyingId(), request.expiry(), request.strike(),
                normalizeCallPut(request.callPut()), intValue(request.multiplier(), 1),
                doubleValue(request.tickSize(), 0.01), intValue(request.lotSize(), 1),
                request.active() == null || request.active());
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "instrument already exists: " + id);
        }
        return Map.of("id", id, "created", true);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable String id, @RequestBody InstrumentRequest request) {
        int updated = jdbc.update("""
            UPDATE instruments SET
                exchange = COALESCE(?, exchange),
                product = COALESCE(?, product),
                instrument_type = COALESCE(?, instrument_type),
                underlying_id = COALESCE(?, underlying_id),
                expiry = COALESCE(?, expiry),
                strike = COALESCE(?, strike),
                call_put = COALESCE(?, call_put),
                multiplier = COALESCE(?, multiplier),
                tick_size = COALESCE(?, tick_size),
                lot_size = COALESCE(?, lot_size),
                active = COALESCE(?, active)
            WHERE id = ?
            """, request.exchange(), request.product(),
            request.instrumentType() == null ? null : normalizeType(request.instrumentType()),
            request.underlyingId(), request.expiry(), request.strike(),
            request.callPut() == null ? null : normalizeCallPut(request.callPut()),
            request.multiplier(), request.tickSize(), request.lotSize(), request.active(), id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown instrument: " + id);
        }
        return Map.of("id", id, "updated", updated);
    }

    private static String requireId(String id) {
        if (id == null || id.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instrument id is required");
        }
        return id.trim();
    }

    private static String normalizeType(String type) {
        String normalized = type == null ? "FUTURE" : type.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("FUTURE") && !normalized.equals("OPTION")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instrumentType must be FUTURE or OPTION");
        }
        return normalized;
    }

    private static String normalizeCallPut(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("C") && !normalized.equals("P")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "callPut must be C or P");
        }
        return normalized;
    }

    private static String value(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static int intValue(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static double doubleValue(Double value, double fallback) {
        return value == null ? fallback : value;
    }
}
