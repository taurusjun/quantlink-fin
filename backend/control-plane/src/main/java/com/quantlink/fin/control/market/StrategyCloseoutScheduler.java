package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.quantlink.fin.control.api.CommonConfigStore;
import com.quantlink.fin.control.api.EmergencyController;
import com.quantlink.fin.control.mapper.InstrumentSessionMapper;
import com.quantlink.fin.control.mapper.StrategyPositionMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-strategy closeout, following trading's squareoff model: each strategy
 * owns its instruments/positions, so only strategy_positions are flattened.
 */
@Component
public class StrategyCloseoutScheduler {
    private static final Logger log = LoggerFactory.getLogger(StrategyCloseoutScheduler.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final StrategyPositionMapper positionMapper;
    private final InstrumentSessionMapper sessionMapper;
    private final CommonConfigStore commonConfigStore;
    private final EmergencyController emergencyController;
    private final Set<String> handled = ConcurrentHashMap.newKeySet();

    public StrategyCloseoutScheduler(StrategyPositionMapper positionMapper,
                                     InstrumentSessionMapper sessionMapper,
                                     CommonConfigStore commonConfigStore,
                                     EmergencyController emergencyController) {
        this.positionMapper = positionMapper;
        this.sessionMapper = sessionMapper;
        this.commonConfigStore = commonConfigStore;
        this.emergencyController = emergencyController;
    }

    @Scheduled(fixedDelay = 30_000)
    public void closeout() {
        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalTime nowTime = LocalTime.now(ZONE);
        LocalDate today = LocalDate.now(ZONE);
        for (String strategyId : positionMapper.listStrategyIdsForScheduler()) {
            List<Map<String, Object>> positions = positionMapper.listByStrategy(strategyId);
            boolean hasPosition = positions.stream().anyMatch(row -> {
                int longQty = intValue(row.get("long_qty"));
                int shortQty = intValue(row.get("short_qty"));
                return longQty != shortQty;
            });
            if (!hasPosition) continue;

            Map<String, Object> common = commonConfigStore.effective(strategyId);
            int closeoutMinutes = intValue(common.get("closeout_before_end_minutes"), 3);
            for (Map<String, Object> position : positions) {
                int longQty = intValue(position.get("long_qty"));
                int shortQty = intValue(position.get("short_qty"));
                if (longQty == shortQty) continue;
                String instrumentId = String.valueOf(position.get("instrument_id"));
                for (Map<String, Object> session : sessionMapper.findSessions(instrumentId)) {
                    LocalTime start = time(session.get("start_time"));
                    LocalTime end = time(session.get("end_time"));
                    if (start == null || end == null) continue;
                    boolean overnight = !end.isAfter(start);
                    boolean active = overnight
                        ? (!nowTime.isBefore(start) || !nowTime.isAfter(end))
                        : (!nowTime.isBefore(start) && !nowTime.isAfter(end));
                    if (!active) continue;
                    LocalDate sessionDate = overnight && !nowTime.isAfter(end)
                        ? today.minusDays(1) : today;
                    LocalDateTime sessionEnd = LocalDateTime.of(
                        sessionDate.plusDays(overnight ? 1 : 0), end);
                    String key = strategyId + ":" + instrumentId + ":" + session.get("session_type")
                        + ":" + sessionDate;
                    if (!now.isBefore(sessionEnd.minusMinutes(closeoutMinutes))
                        && handled.add(key)) {
                        try {
                            emergencyController.flattenStrategy(
                                Map.of("strategyId", strategyId), null);
                        } catch (Exception ex) {
                            handled.remove(key);
                            log.error("[closeout] flatten failed {}: {}", strategyId, ex.getMessage(), QuantLinkLog.event("fin.control.market_data.strategy_closeout_scheduler"));
                        }
                        // P0-06/P2-03: keep scanning the remaining strategies.
                        // Returning here let one strategy block every later
                        // closeout in the same 30s pass.
                        break;
                    }
                }
            }
        }
    }

    private static LocalTime time(Object value) {
        if (value == null || String.valueOf(value).isBlank()) return null;
        try {
            return LocalTime.parse(String.valueOf(value).substring(0, 5));
        } catch (Exception ex) {
            return null;
        }
    }

    private static int intValue(Object value) {
        return intValue(value, 0);
    }

    private static int intValue(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }
}
