package com.quantlink.fin.control.api;

import com.quantlink.fin.control.market.VenueShadowCompareService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/reconciliation")
public class VenueShadowCompareController {
    private final VenueShadowCompareService service;

    public VenueShadowCompareController(VenueShadowCompareService service) {
        this.service = service;
    }

    @GetMapping("/shadow")
    public Map<String, Object> shadow() {
        return service.compare();
    }
}
