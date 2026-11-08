package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/system-alerts")
public class SystemAlertController {
    public record SilenceRequest(int minutes) {
    }

    private final SystemAlertMapper mapper;

    public SystemAlertController(SystemAlertMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "OPEN") String status) {
        return mapper.list(status == null ? "OPEN" : status.toUpperCase());
    }

    @PostMapping("/{id}/ack")
    public Map<String, Object> ack(@PathVariable long id, Principal principal) {
        int updated = mapper.ack(id, principal == null ? "system" : principal.getName());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "alert not ackable");
        return Map.of("alertId", id, "status", "ACK");
    }

    @PostMapping("/{id}/silence")
    public Map<String, Object> silence(@PathVariable long id,
                                       @RequestBody SilenceRequest request,
                                       Principal principal) {
        int minutes = Math.max(1, Math.min(1440, request.minutes()));
        int updated = mapper.silence(id, minutes,
            principal == null ? "system" : principal.getName());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "alert not silencable");
        return Map.of("alertId", id, "status", "SILENCED", "minutes", minutes);
    }

    @PostMapping("/{id}/resolve")
    public Map<String, Object> resolve(@PathVariable long id) {
        int updated = mapper.resolveById(id);
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "alert already resolved");
        return Map.of("alertId", id, "status", "RESOLVED");
    }
}
