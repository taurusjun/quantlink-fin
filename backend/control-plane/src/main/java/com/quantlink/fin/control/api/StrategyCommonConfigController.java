package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CommonConfigMapper;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategies/{id}/common-config")
public class StrategyCommonConfigController {
    private final CommonConfigMapper mapper;
    private final CommonConfigStore store;
    private final AuditMapper auditMapper;

    public StrategyCommonConfigController(CommonConfigMapper mapper, CommonConfigStore store,
                                          AuditMapper auditMapper) {
        this.mapper = mapper;
        this.store = store;
        this.auditMapper = auditMapper;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String id) {
        return store.effective(id);
    }

    @DeleteMapping
    public Map<String, Object> reset(@PathVariable String id, Principal principal) {
        mapper.deleteOverride(id);
        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "COMMON_CONFIG_RESET", id, "{}");
        return store.effective(id);
    }

    @PutMapping
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody Map<String, Object> body,
                                      Principal principal) {
        mapper.upsertOverride(CommonConfigPayload.fromBody(id, body));
        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "COMMON_CONFIG_UPDATE", id, "{}");
        return store.effective(id);
    }
}
