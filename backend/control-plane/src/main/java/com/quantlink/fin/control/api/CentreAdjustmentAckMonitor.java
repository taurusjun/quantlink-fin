package com.quantlink.fin.control.api;

import com.quantlink.logging.QuantLinkLog;

import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * A centre adjustment the centre service has not applied in time gets a TIMEOUT receipt
 * once, is logged and pushed to the chain page: the centre service is not running, or it
 * cannot reach the control plane (docs/architecture/33 §5.2). The instruction stays: it
 * applies when the service comes back, and the page shows both receipts.
 */
@Component
public class CentreAdjustmentAckMonitor {
    private static final Logger log = LoggerFactory.getLogger(CentreAdjustmentAckMonitor.class);

    private final CentreAdjustmentMapper mapper;
    private final CentreAdjustmentController controller;
    private final int timeoutSeconds;

    public CentreAdjustmentAckMonitor(CentreAdjustmentMapper mapper, CentreAdjustmentController controller,
                                      @Value("${qf.centreAdjust.ackTimeoutSeconds:15}") int timeoutSeconds) {
        this.mapper = mapper;
        this.controller = controller;
        this.timeoutSeconds = Math.max(5, timeoutSeconds);
    }

    @Scheduled(fixedDelay = 5_000)
    public void check() {
        for (Map<String, Object> row : mapper.overdue(timeoutSeconds)) {
            String chainId = String.valueOf(row.get("chain_id"));
            long revision = ((Number) row.get("revision")).longValue();
            try {
                if (!controller.timedOut(chainId, revision, timeoutSeconds)) continue;
                log.error("[centre-adjust] {} revision {} not applied by the centre service within {}s",
                    chainId, revision, timeoutSeconds, QuantLinkLog.event("fin.control.system.centre_adjustment_ack_monitor"));
            } catch (RuntimeException ex) {
                log.error("[centre-adjust] timeout of {} revision {} not recorded: {}", chainId, revision,
                    ex.getMessage(), QuantLinkLog.event("fin.control.system.centre_adjustment_ack_monitor"));
            }
        }
    }
}
