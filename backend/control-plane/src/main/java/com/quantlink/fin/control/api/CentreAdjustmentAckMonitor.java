package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.CentreAdjustmentMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * A centre adjustment the centre service has not applied in time is marked timed out
 * once, logged and pushed to the chain page: the centre service is not running, or it
 * cannot reach the control plane (docs/architecture/33 §5.1). There is no strategy to
 * file a strategy alert under; the page shows the timeout on the version itself.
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
            long id = ((Number) row.get("id")).longValue();
            if (mapper.markTimeout(id) == 0) continue;
            String chainId = String.valueOf(row.get("chain_id"));
            log.error("[centre-adjust] {} revision {} not applied by the centre service within {}s",
                chainId, row.get("revision"), timeoutSeconds);
            try {
                controller.broadcast(chainId);
            } catch (RuntimeException ex) {
                log.error("[centre-adjust] timeout of {} not pushed: {}", chainId, ex.getMessage());
            }
        }
    }
}
