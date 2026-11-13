package com.quantlink.fin.control.api;

import com.quantlink.fin.control.indicator.IndicatorCatalogService;
import com.quantlink.fin.control.indicator.IndicatorGateService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/indicators")
public class IndicatorCatalogController {
    public record CreateBody(String counterpartyId, String exchange, String instrumentId,
                             String timeframe, Integer period, String displayName) {
    }

    public record RenameBody(String displayName) {
    }

    public record AckBody(String engineId, String counterpartyId, String requestId,
                           String targetType, Long deltaId, String snapshotId,
                           String catalogEpoch, Long catalogVersion, String status,
                           String appliedChecksum, String operatorSetHash,
                           String errorCode, String errorDetail) {
    }

    public record LeaseBody(String counterpartyId, String engineId, String agentId,
                            Long ttlSeconds) {
    }

    public record ValueBody(String engineId, String counterpartyId, String indicatorId,
                            Double value, Long eventAsOfMillis, Long seq,
                            Long tokenEpoch, Long fencingToken, String status) {
    }

    private final IndicatorCatalogService service;
    private final IndicatorGateService gate;

    public IndicatorCatalogController(IndicatorCatalogService service,
                                      IndicatorGateService gate) {
        this.service = service;
        this.gate = gate;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody CreateBody body, Principal principal) {
        try {
            var result = service.create(new IndicatorCatalogService.CreateRequest(
                body.counterpartyId(), body.exchange(), body.instrumentId(),
                body.timeframe(), body.period() == null ? 0 : body.period(),
                body.displayName()), principal == null ? "system" : principal.getName());
            return Map.of("indicatorId", result.indicatorId(), "created", result.created(),
                "catalogVersion", result.catalogVersion(), "catalogEpoch", result.catalogEpoch());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @GetMapping
    public List<Map<String, Object>> list(
            @RequestParam(required = false) String counterpartyId) {
        return counterpartyId == null || counterpartyId.isBlank()
            ? service.listAll() : service.list(counterpartyId);
    }

    @GetMapping("/catalog/{counterpartyId}")
    public List<Map<String, Object>> catalog(@PathVariable String counterpartyId) {
        return service.list(counterpartyId);
    }

    @GetMapping("/catalog/{counterpartyId}/delta")
    public List<Map<String, Object>> delta(@PathVariable String counterpartyId,
                                           @RequestParam(defaultValue = "0") long fromVersion) {
        return service.delta(counterpartyId, Math.max(0, fromVersion));
    }

    @GetMapping("/gate")
    public IndicatorGateService.Decision gate(@RequestParam String strategyId) {
        return gate.canOpen(strategyId, System.currentTimeMillis());
    }

    @GetMapping("/engines")
    public List<Map<String, Object>> engines() {
        return service.engines();
    }

    @GetMapping("/leases")
    public List<Map<String, Object>> leases() {
        return service.leases();
    }

    @GetMapping("/acks")
    public List<Map<String, Object>> acks(@RequestParam(defaultValue = "20") int limit) {
        return service.acknowledgements(limit);
    }

    @GetMapping("/{indicatorId}")
    public Map<String, Object> get(@PathVariable String indicatorId) {
        try {
            return service.get(indicatorId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
    }

    @GetMapping("/{indicatorId}/history")
    public List<Map<String, Object>> history(@PathVariable String indicatorId,
                                             @RequestParam(defaultValue = "120") int limit) {
        return service.history(indicatorId, limit);
    }

    @GetMapping("/{indicatorId}/versions")
    public List<Map<String, Object>> versions(@PathVariable String indicatorId) {
        service.get(indicatorId);
        return List.of();
    }

    @PutMapping("/{indicatorId}")
    public Map<String, Object> update(@PathVariable String indicatorId,
                                      @RequestBody Map<String, Object> body) {
        Object displayName = body.get("displayName") != null
            ? body.get("displayName") : body.get("name");
        try {
            return service.rename(indicatorId, displayName == null ? null : String.valueOf(displayName));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
    }

    @PatchMapping("/{indicatorId}")
    public Map<String, Object> rename(@PathVariable String indicatorId,
                                      @RequestBody RenameBody body) {
        try {
            return service.rename(indicatorId, body.displayName());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
    }

    @PostMapping("/{indicatorId}/disable")
    public Map<String, Object> disable(@PathVariable String indicatorId) {
        return toggle(indicatorId, false);
    }

    @PostMapping("/{indicatorId}/enable")
    public Map<String, Object> enable(@PathVariable String indicatorId) {
        return toggle(indicatorId, true);
    }

    @DeleteMapping("/{indicatorId}")
    public Map<String, Object> delete(@PathVariable String indicatorId) {
        try {
            return service.delete(indicatorId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/ack")
    public Map<String, Object> ack(@RequestBody AckBody body) {
        try {
            return service.acknowledge(new IndicatorCatalogService.AckRequest(
                body.engineId(), body.counterpartyId(), body.requestId(), body.targetType(),
                body.deltaId(), body.snapshotId(), body.catalogEpoch(),
                body.catalogVersion() == null ? 0 : body.catalogVersion(), body.status(),
                body.appliedChecksum(), body.operatorSetHash(), body.errorCode(),
                body.errorDetail()));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (org.springframework.dao.DataAccessException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                ex.getMostSpecificCause().getMessage());
        }
    }

    @PostMapping("/lease/acquire")
    public Map<String, Object> acquire(@RequestBody LeaseBody body) {
        try {
            return lease(service.acquireLease(new IndicatorCatalogService.LeaseRequest(
                body.counterpartyId(), body.engineId(), body.agentId(),
                body.ttlSeconds() == null ? 60 : body.ttlSeconds())));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/lease/{counterpartyId}/renew")
    public Map<String, Object> renew(@PathVariable String counterpartyId,
                                     @RequestParam String engineId,
                                     @RequestParam long fencingToken,
                                     @RequestParam(defaultValue = "60") long ttlSeconds) {
        try {
            return lease(service.renewLease(counterpartyId, engineId, fencingToken, ttlSeconds));
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/lease/{counterpartyId}/release")
    public Map<String, Object> release(@PathVariable String counterpartyId,
                                       @RequestParam String engineId,
                                       @RequestParam long fencingToken) {
        try {
            return service.releaseLease(counterpartyId, engineId, fencingToken);
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    private Map<String, Object> toggle(String indicatorId, boolean enabled) {
        try {
            return service.setEnabled(indicatorId, enabled);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    private static Map<String, Object> lease(IndicatorCatalogService.Lease lease) {
        return Map.of("counterpartyId", lease.counterpartyId(), "leaseId", lease.leaseId(),
            "ownerEngineId", lease.ownerEngineId(), "tokenEpoch", lease.tokenEpoch(),
            "fencingToken", lease.fencingToken(), "status", lease.status(),
            "expiresAt", lease.expiresAt().toString());
    }

    @PostMapping("/engines/register")
    public Map<String, Object> registerEngine(@RequestBody Map<String, String> body) {
        try {
            return service.registerEngine(body.get("engineId"), body.get("counterpartyId"),
                body.get("agentId"), body.get("hostname"));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/engines/{engineId}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String engineId) {
        try {
            return service.heartbeat(engineId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
    }

    @PostMapping("/values")
    public Map<String, Object> value(@RequestBody ValueBody body) {
        try {
            return service.publishValue(body.engineId(), body.counterpartyId(),
                body.indicatorId(), body.value() == null ? 0 : body.value(),
                body.eventAsOfMillis() == null ? System.currentTimeMillis() : body.eventAsOfMillis(),
                body.seq() == null ? 0 : body.seq(),
                body.tokenEpoch() == null ? 0 : body.tokenEpoch(),
                body.fencingToken() == null ? 0 : body.fencingToken(), body.status());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/{indicatorId}/bind")
    public Map<String, Object> bind(@PathVariable String indicatorId,
                                    @RequestBody Map<String, Object> body) {
        try {
            Object deployment = body.get("deploymentId");
            Long deploymentId = deployment instanceof Number n ? n.longValue() : null;
            return service.bind(String.valueOf(body.get("strategyId")), indicatorId, deploymentId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/recovery/bump")
    public Map<String, Object> bumpTokenEpoch(@RequestBody Map<String, String> body) {
        try {
            return service.advanceTokenEpoch(body.get("counterpartyId"), body.get("reason"));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @GetMapping("/recovery/hwm")
    public Map<String, Object> hwm(@RequestParam String counterpartyId) {
        try {
            return service.hwmStatus(counterpartyId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage());
        }
    }

    @PostMapping("/producer-lost/{counterpartyId}")
    public Map<String, Object> producerLost(@PathVariable String counterpartyId) {
        return service.producerLost(counterpartyId);
    }
}
