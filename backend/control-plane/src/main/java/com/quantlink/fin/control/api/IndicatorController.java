package com.quantlink.fin.control.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * V1 indicator API is retired. V2 uses /api/v1/indicators (catalog) and
 * /api/v1/indicators/values. Keeping a 410 makes the removal explicit instead
 * of returning a 500 from the dropped indicator_defs/indicator_values tables.
 */
@RestController
@RequestMapping("/api/v1/legacy-indicators")
public class IndicatorController {
    @RequestMapping("/**")
    public ResponseEntity<Map<String, Object>> gone() {
        return ResponseEntity.status(HttpStatus.GONE).body(Map.of(
            "error", "legacy indicator API removed",
            "replacement", "/api/v1/indicators"));
    }
}
