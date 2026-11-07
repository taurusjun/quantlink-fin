package com.quantlink.fin.control.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/strategy-runtime")
public class StrategyRuntimeController {
    private final CommonConfigStore commonConfigStore;

    public StrategyRuntimeController(CommonConfigStore commonConfigStore) {
        this.commonConfigStore = commonConfigStore;
    }

    @GetMapping("/common")
    public Map<String, Object> common(@RequestParam String strategyId) {
        return commonConfigStore.effective(strategyId);
    }
}
