package com.quantlink.fin.control.api;

import com.quantlink.fin.control.mapper.StrategyDeploymentMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Marks deployments FAILED when the agent never ACKs an ACTIVE generation. */
@Component
public class DeploymentAckMonitor {
    private final StrategyDeploymentMapper deployments;
    private final int timeoutSeconds;

    public DeploymentAckMonitor(StrategyDeploymentMapper deployments,
                                @Value("${qf.deployment.ackTimeoutSeconds:60}") int timeoutSeconds) {
        this.deployments = deployments;
        this.timeoutSeconds = Math.max(5, timeoutSeconds);
    }

    @Scheduled(fixedDelay = 10_000)
    public void check() {
        for (Map<String, Object> row : deployments.staleActive(timeoutSeconds)) {
            long id = ((Number) row.get("deployment_id")).longValue();
            deployments.markFailed(id, "deployment ACK timeout after "
                + timeoutSeconds + "s; generation=" + row.get("generation"));
            System.err.println("[deployment] ACK timeout deployment=" + id);
        }
    }
}
