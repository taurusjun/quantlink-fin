package com.quantlink.fin.control.api;
import org.springframework.dao.DuplicateKeyException;

import com.quantlink.fin.control.mapper.InstrumentMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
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

    private final InstrumentMapper mapper;

    public InstrumentController(InstrumentMapper mapper) {
        this.mapper = mapper;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody InstrumentRequest request) {
        String id = requireId(request.id());
        String type = normalizeType(request.instrumentType());
        // No default tick: a guessed one is silently wrong for every consumer
        // (order rounding, the option panel's band floor).
        double tickSize = requireTick(request.tickSize());
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("exchange", value(request.exchange(), "SHFE"));
        row.put("product", value(request.product(), id));
        row.put("instrumentType", type);
        row.put("underlyingId", request.underlyingId());
        row.put("expiry", request.expiry());
        row.put("strike", request.strike());
        row.put("callPut", normalizeCallPut(request.callPut()));
        row.put("multiplier", intValue(request.multiplier(), 1));
        row.put("tickSize", tickSize);
        row.put("lotSize", intValue(request.lotSize(), 1));
        row.put("active", request.active() == null || request.active());
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "instrument already exists: " + id);
        }
        return Map.of("id", id, "created", true);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable String id, @RequestBody InstrumentRequest request) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("exchange", request.exchange());
        row.put("product", request.product());
        row.put("instrumentType", request.instrumentType() == null ? null : normalizeType(request.instrumentType()));
        row.put("underlyingId", request.underlyingId());
        row.put("expiry", request.expiry());
        row.put("strike", request.strike());
        row.put("callPut", request.callPut() == null ? null : normalizeCallPut(request.callPut()));
        row.put("multiplier", request.multiplier());
        row.put("tickSize", request.tickSize() == null ? null : requireTick(request.tickSize()));
        row.put("lotSize", request.lotSize());
        row.put("active", request.active());
        int updated = mapper.update(row);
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

    private static double requireTick(Double tickSize) {
        if (tickSize == null || !(tickSize > 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "tickSize is required and must be positive");
        }
        return tickSize;
    }
}
