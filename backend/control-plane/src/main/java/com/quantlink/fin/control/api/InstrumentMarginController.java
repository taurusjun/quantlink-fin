package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.InstrumentMarginMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/instrument-margins")
public class InstrumentMarginController {
    private final InstrumentMarginMapper mapper;

    public InstrumentMarginController(InstrumentMarginMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) String accountId) {
        return accountId == null || accountId.isBlank()
            ? mapper.listAll() : mapper.listByAccount(accountId);
    }

    @PostMapping("/import")
    public Map<String, Object> importRows(@RequestBody List<Map<String, Object>> rows) {
        int imported = 0;
        for (Map<String, Object> row : rows) {
            String accountId = text(row, "account_id", "accountId");
            String instrumentId = text(row, "instrument_id", "instrumentId");
            if (accountId.isBlank() || instrumentId.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "account_id and instrument_id are required");
            }
            if (mapper.countAccount(accountId) == 0 || mapper.countInstrument(instrumentId) == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "unknown account/instrument: " + accountId + "/" + instrumentId);
            }
            mapper.upsert(toRow(accountId, instrumentId, row));
            imported++;
        }
        return Map.of("imported", imported);
    }

    @PutMapping("/{accountId}/{instrumentId}/{hedgeFlag}")
    public Map<String, Object> upsert(@PathVariable String accountId,
                                      @PathVariable String instrumentId,
                                      @PathVariable String hedgeFlag,
                                      @RequestBody Map<String, Object> body) {
        if (mapper.countAccount(accountId) == 0 || mapper.countInstrument(instrumentId) == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "unknown account/instrument");
        }
        Map<String, Object> row = toRow(accountId, instrumentId, body);
        row.put("hedgeFlag", hedgeFlag);
        mapper.upsert(row);
        return Map.of("updated", true);
    }

    private static Map<String, Object> toRow(String accountId, String instrumentId,
                                             Map<String, Object> body) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("accountId", accountId);
        row.put("instrumentId", instrumentId);
        row.put("exchange", text(body, "exchange"));
        row.put("hedgeFlag", text(body, "hedge_flag", "hedgeFlag").isBlank()
            ? "SPECULATION" : text(body, "hedge_flag", "hedgeFlag"));
        row.put("longMarginByMoney", number(body, "long_margin_ratio_by_money", "longMarginByMoney"));
        row.put("longMarginByVolume", number(body, "long_margin_ratio_by_volume", "longMarginByVolume"));
        row.put("shortMarginByMoney", number(body, "short_margin_ratio_by_money", "shortMarginByMoney"));
        row.put("shortMarginByVolume", number(body, "short_margin_ratio_by_volume", "shortMarginByVolume"));
        row.put("isRelative", bool(body, "is_relative", "isRelative"));
        return row;
    }

    private static String text(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value != null && !String.valueOf(value).isBlank()) return String.valueOf(value);
        }
        return "";
    }

    private static double number(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value instanceof Number n) return n.doubleValue();
            if (value != null) {
                try { return Double.parseDouble(String.valueOf(value)); } catch (Exception ignored) { }
            }
        }
        return 0;
    }

    private static boolean bool(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value instanceof Boolean b) return b;
            if (value != null) return Boolean.parseBoolean(String.valueOf(value));
        }
        return false;
    }
}
