package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.AuditMapper;
import com.quantlink.fin.control.mapper.CommonConfigMapper;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/common-config/defaults")
public class CommonConfigDefaultsController {
    private final CommonConfigMapper mapper;
    private final CommonConfigStore store;
    private final AuditMapper auditMapper;

    public CommonConfigDefaultsController(CommonConfigMapper mapper, CommonConfigStore store,
                                          AuditMapper auditMapper) {
        this.mapper = mapper;
        this.store = store;
        this.auditMapper = auditMapper;
    }

    @GetMapping
    public Map<String, Object> get() {
        return store.global();
    }

    @PutMapping
    public Map<String, Object> update(@RequestBody Map<String, Object> body, Principal principal) {
        mapper.upsertGlobal(CommonConfigPayload.fromBody("GLOBAL", body));
        auditMapper.insert(principal == null ? "system" : principal.getName(),
            "COMMON_CONFIG_DEFAULT_UPDATE", "GLOBAL", "{}");
        return store.global();
    }
}
