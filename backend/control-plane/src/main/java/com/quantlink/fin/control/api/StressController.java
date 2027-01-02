package com.quantlink.fin.control.api;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

/**
 * Stress test of a chain's position (docs/architecture/33 §8). The strategy process computes it;
 * this controller validates, forwards and returns (P0: management never computes). A stress test
 * changes nothing, so it is neither stored nor audited.
 */
@RestController
public class StressController {
    private static final Logger log = LoggerFactory.getLogger(StressController.class);
    private static final long ANSWER_MS = 8_000;
    private static final long POLL_MS = 20_000;

    private final StressBroker broker;

    public StressController(StressBroker broker) {
        this.broker = broker;
    }

    /** Futures move in percent, the rest in vol points; see the strategy's {@code StressTest.Request}. */
    public record StressRequest(String chainId, Double forwardPct, Double atm, Double skew, Double curvature,
                                Boolean stickyStrike) {
    }

    @PostMapping("/api/v1/strategies/{strategyId}/stress")
    public Map<String, Object> stress(@PathVariable String strategyId, @RequestBody StressRequest body)
            throws InterruptedException {
        if (body.chainId() == null || body.chainId().isBlank()) throw bad("chainId is required");
        StressBroker.Request request = new StressBroker.Request(UUID.randomUUID().toString(), body.chainId(),
            number("forwardPct", body.forwardPct(), 50), number("atm", body.atm(), 100),
            number("skew", body.skew(), 100), number("curvature", body.curvature(), 100),
            Boolean.TRUE.equals(body.stickyStrike()));
        if (!broker.online(strategyId, System.currentTimeMillis())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "策略 " + strategyId + " 不在线，压力测试由策略进程计算");
        }
        log.info("stress strategyId={} chain={} stressId={}", strategyId, request.chainId(), request.requestId(), QuantLinkLog.event("fin.control.system.stress_controller"));
        Map<String, Object> result = broker.ask(strategyId, request, ANSWER_MS);
        if (result == null) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,
                "策略 " + strategyId + " 在 " + ANSWER_MS / 1000 + " 秒内没有返回压力测试结果");
        }
        return result;
    }

    /** The strategy waits here for its next request; 204 when none came. */
    @GetMapping("/api/v1/strategy-runtime/stress/next")
    public ResponseEntity<StressBroker.Request> next(@RequestParam String strategyId) throws InterruptedException {
        StressBroker.Request request = broker.next(strategyId, POLL_MS);
        return request == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(request);
    }

    @PostMapping("/api/v1/strategy-runtime/stress/result")
    public Map<String, Object> result(@RequestBody Map<String, Object> result) {
        String requestId = result.get("requestId") instanceof String id ? id : "";
        if (requestId.isBlank()) throw bad("requestId is required");
        return Map.of("delivered", broker.answer(requestId, result));
    }

    private static double number(String name, Double value, double limit) {
        if (value == null) return 0;
        if (!(Math.abs(value) <= limit)) throw bad(name + " must be within ±" + (int) limit + ": " + value);
        return value;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
