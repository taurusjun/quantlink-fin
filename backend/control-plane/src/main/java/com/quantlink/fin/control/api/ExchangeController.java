package com.quantlink.fin.control.api;

import com.quantlink.fin.control.aeron.ManualOrderPublisher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/exchanges")
public class ExchangeController {
    private final ManualOrderPublisher publisher;

    public ExchangeController(ManualOrderPublisher publisher) {
        this.publisher = publisher;
    }

    @GetMapping
    public List<Map<String, Object>> venues() {
        return List.of(
            Map.of("id", "SIM", "name", "开发模拟", "type", "DEV",
                "enabled", true, "detail", "进程内 SimExchange，仅开发/测试，不是 T-027 模拟交易所"),
            Map.of("id", "CTP", "name", "CTP 真实柜台", "type", "CTP",
                "enabled", false, "detail", "C++ CTP Adapter 尚未接入管理面")
        );
    }
}
