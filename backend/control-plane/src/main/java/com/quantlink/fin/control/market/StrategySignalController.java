package com.quantlink.fin.control.market;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/strategies")
public class StrategySignalController {
    private final StrategySignalService signals;

    public StrategySignalController(StrategySignalService signals) {
        this.signals = signals;
    }

    @GetMapping("/signals")
    public List<StrategySignalService.Signal> signals() {
        return signals.snapshot();
    }
}
