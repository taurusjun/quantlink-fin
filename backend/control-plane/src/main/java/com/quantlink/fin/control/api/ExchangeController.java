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
            Map.of("id", "SIM", "name", "模拟交易所", "type", "SIM",
                "enabled", true, "detail", "进程内 SimExchange · 即时成交"),
            Map.of("id", "CTP", "name", "CTP / SimNow", "type", "CTP",
                "enabled", publisher.connected(), "detail",
                publisher.connected() ? "Aeron 桥已连接" : "CTP bridge 未连接")
        );
    }
}
