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
            Map.of("id", "SIMLOCAL", "name", "SimLocal", "type", "SIM",
                "enabled", true, "detail", "进程内模拟交易所，仅开发/测试"),
            Map.of("id", "SIMNOW", "name", "SimNow 测试柜台", "type", "SIMNOW",
                "enabled", publisher.connected(),
                "detail", publisher.connected()
                    ? "C++ CTP Adapter → SimNow 测试柜台" : "C++ CTP Adapter 未连接"),
            Map.of("id", "SIMSHENGLI", "name", "SimShengli", "type", "SIMSHENGLI",
                "enabled", false, "detail", "盛立模拟环境 · 仅日盘可用（夜盘前置关闭）")
        );
    }
}
