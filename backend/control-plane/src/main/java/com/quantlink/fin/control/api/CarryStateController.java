package com.quantlink.fin.control.api;

import com.quantlink.logging.QuantLinkLog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.CarryDeskMapper;
import com.quantlink.fin.control.mapper.StrategyCenterMapper;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import com.quantlink.fin.control.market.TradingCalendarService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Receives the carry runner's snapshot: stores it, samples the IV series for
 * the band task and forwards the event over WebSocket. The control plane does
 * not touch any value inside the snapshot.
 */
@RestController
@RequestMapping("/api/v1/strategy/carry-state")
public class CarryStateController {
    public static final String STRATEGY_TYPE = "carry_vol";
    static final String EVENT_TYPE = "carry_state";
    /** One cumulative sample per strategy / expiry / minute. */
    static final long SAMPLE_INTERVAL_MS = 60_000;
    private static final Logger log = LoggerFactory.getLogger(CarryStateController.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CarryDeskMapper mapper;
    private final StrategyCenterMapper strategies;
    private final MarketDataBroadcaster broadcaster;
    private final TradingCalendarService tradingCalendar;
    private final Map<String, Long> lastSampleAt = new ConcurrentHashMap<>();
    private volatile long lastCalendarWarnAt;

    public CarryStateController(CarryDeskMapper mapper, StrategyCenterMapper strategies,
                                MarketDataBroadcaster broadcaster,
                                TradingCalendarService tradingCalendar) {
        this.mapper = mapper;
        this.strategies = strategies;
        this.broadcaster = broadcaster;
        this.tradingCalendar = tradingCalendar;
    }

    @PostMapping
    public Map<String, Object> publish(@RequestBody Map<String, Object> body) {
        String strategyId = text(body.get("strategyId"));
        if (strategyId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategyId is required");
        }
        Map<String, Object> strategy = strategies.findStrategy(strategyId);
        if (strategy == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown strategy: " + strategyId);
        }
        if (!STRATEGY_TYPE.equals(String.valueOf(strategy.get("strategy_type")))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "strategy is not a " + STRATEGY_TYPE + " strategy: " + strategyId);
        }
        String json;
        String event;
        try {
            json = JSON.writeValueAsString(body);
            Map<String, Object> payload = new LinkedHashMap<>(body);
            payload.put("type", EVENT_TYPE);
            payload.put("ageMs", 0L);
            payload.put("stale", false);
            event = JSON.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "state is not serializable");
        }
        mapper.upsertState(strategyId, text(body.get("orsId")), text(body.get("version")), json);
        sample(strategyId, body);
        broadcaster.broadcast(event);
        return Map.of("stored", true, "strategyId", strategyId);
    }

    void sample(String strategyId, Map<String, Object> body) {
        String product = text(body.get("product"));
        if (product.isBlank()) return;
        long now = System.currentTimeMillis();
        String tradingDay = null;
        for (Map<String, Object> expiry : CarrySnapshotView.rows(body.get("expiries"))) {
            Map<String, Object> model = expiry.get("model") instanceof Map<?, ?> map
                ? cast(map) : Map.of();
            Object atmVol = model.get("atmVol");
            if (!(atmVol instanceof Number) || !"OK".equals(expiry.get("marketStatus"))) continue;
            String key = strategyId + "\u0000" + expiry.get("expiry");
            Long last = lastSampleAt.get(key);
            if (last != null && now - last < SAMPLE_INTERVAL_MS) continue;
            if (tradingDay == null) {
                tradingDay = tradingDay(strategyId, now);
                // Without the trading day a sample would land on the wrong day's
                // band input (night session); skip it and retry on the next snapshot.
                if (tradingDay == null) return;
            }
            lastSampleAt.put(key, now);
            mapper.upsertSample(strategyId, (int) CarrySnapshotView.number(expiry.get("expiry")),
                tradingDay, product, CarrySnapshotView.number(atmVol),
                CarrySnapshotView.number(model.get("skew")));
        }
    }

    /** The current trading day, or null (logged at most once a minute) when the calendar cannot tell. */
    private String tradingDay(String strategyId, long now) {
        try {
            return tradingCalendar.tradingDayForNow().toString();
        } catch (RuntimeException ex) {
            if (now - lastCalendarWarnAt >= SAMPLE_INTERVAL_MS) {
                lastCalendarWarnAt = now;
                log.warn("[carry-state] trading day unavailable; IV samples skipped strategyId={} reason={}",
                    strategyId, ex.toString(), QuantLinkLog.event("fin.control.system.carry_state_controller"));
            }
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
