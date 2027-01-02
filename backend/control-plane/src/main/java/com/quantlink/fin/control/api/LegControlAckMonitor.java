package com.quantlink.fin.control.api;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.LegControlMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * A control change the strategy has neither applied nor rejected in time is
 * marked timed out once and raised as a strategy alert: the strategy is not
 * running, or it cannot reach the control plane (docs/architecture/33 §3.3).
 */
@Component
public class LegControlAckMonitor {
    private static final Logger log = LoggerFactory.getLogger(LegControlAckMonitor.class);

    private final LegControlMapper mapper;
    private final StrategyAlertController alerts;
    private final int timeoutSeconds;

    public LegControlAckMonitor(LegControlMapper mapper, StrategyAlertController alerts,
                                @Value("${qf.legControl.ackTimeoutSeconds:15}") int timeoutSeconds) {
        this.mapper = mapper;
        this.alerts = alerts;
        this.timeoutSeconds = Math.max(5, timeoutSeconds);
    }

    @Scheduled(fixedDelay = 5_000)
    public void check() {
        for (Map<String, Object> row : mapper.overdue(timeoutSeconds)) {
            long id = ((Number) row.get("id")).longValue();
            if (mapper.markTimeout(id) == 0) continue;
            String strategyId = String.valueOf(row.get("strategy_id"));
            String instrumentId = String.valueOf(row.get("instrument_id"));
            String message = "control revision " + row.get("revision") + " of " + instrumentId
                + " not applied within " + timeoutSeconds + "s";
            log.error("[leg-control] {} {}", strategyId, message, QuantLinkLog.event("fin.control.system.leg_control_ack_monitor"));
            Object orsId = row.get("ors_id");
            if (orsId == null) continue; // the strategy never reported: there is no ORS to file the alert under
            try {
                alerts.create(new StrategyAlertController.CreateRequest(strategyId, String.valueOf(orsId),
                    instrumentId, "", 0, 0, message, "LEG_CONTROL_TIMEOUT"));
            } catch (RuntimeException ex) {
                log.error("[leg-control] timeout alert not stored: {}", ex.getMessage(), QuantLinkLog.event("fin.control.system.leg_control_ack_monitor"));
            }
        }
    }
}
