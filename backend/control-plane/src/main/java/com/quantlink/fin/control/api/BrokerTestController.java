package com.quantlink.fin.control.api;

import com.quantlink.fin.control.brokertest.BrokerTestMonitor;
import com.quantlink.fin.control.mapper.AuditMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/** Broker acceptance test monitoring; see {@link BrokerTestMonitor}. */
@RestController
@RequestMapping("/api/v1/broker-test")
public class BrokerTestController {
    public record RuleRequest(Integer threshold, Integer windowSeconds, Boolean enabled) {
    }

    private final BrokerTestMonitor monitor;
    private final AuditMapper audit;

    public BrokerTestController(BrokerTestMonitor monitor, AuditMapper audit) {
        this.monitor = monitor;
        this.audit = audit;
    }

    @GetMapping
    public BrokerTestMonitor.Status status() {
        return monitor.status();
    }

    @GetMapping("/alerts")
    public List<Map<String, Object>> alerts(@RequestParam(defaultValue = "200") int limit) {
        return monitor.alerts(limit);
    }

    @PutMapping("/rules/{metric}")
    public BrokerTestMonitor.Status update(@PathVariable String metric, @RequestBody RuleRequest request,
                                           Authentication authentication) {
        if (request.threshold() == null || request.windowSeconds() == null || request.enabled() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "threshold, windowSeconds and enabled are required");
        }
        BrokerTestMonitor.Status status = monitor.update(metric, request.threshold(), request.windowSeconds(),
            request.enabled());
        audit.insert(authentication.getName(), "BROKER_TEST_RULE", metric, CommonConfigPayload.toJson(Map.of(
            "threshold", request.threshold(), "windowSeconds", request.windowSeconds(),
            "enabled", request.enabled())));
        return status;
    }
}
