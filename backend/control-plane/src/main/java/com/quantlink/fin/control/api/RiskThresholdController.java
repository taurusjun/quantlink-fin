package com.quantlink.fin.control.api;

import com.quantlink.fin.control.telemetry.RiskThresholdService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/risk-thresholds")
public class RiskThresholdController {
    public record UpdateRequest(Integer threshold, Integer windowSeconds, Boolean enabled) {
    }

    private final RiskThresholdService service;

    public RiskThresholdController(RiskThresholdService service) {
        this.service = service;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return service.status();
    }

    @PutMapping("/{metric}")
    public Map<String, Object> update(@PathVariable String metric,
                                      @RequestBody UpdateRequest request) {
        if (request == null || request.threshold() == null || request.windowSeconds() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "threshold and windowSeconds are required");
        }
        return service.update(metric, new RiskThresholdService.Update(
            request.threshold(), request.windowSeconds(),
            request.enabled() == null || request.enabled()));
    }
}
