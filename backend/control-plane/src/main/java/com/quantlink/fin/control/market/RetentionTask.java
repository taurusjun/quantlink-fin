package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.RetentionMapper;
import com.quantlink.fin.control.mapper.SystemAlertMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Daily bounded retention for high-volume observability tables. */
@Service
public class RetentionTask {
    private static final Logger log = LoggerFactory.getLogger(RetentionTask.class);
    private final RetentionMapper mapper;
    private final SystemAlertMapper alerts;
    private final int indicatorDays;
    private final int pnlDays;
    private final int reconciliationDays;
    private final long maxBytes;

    public RetentionTask(RetentionMapper mapper, SystemAlertMapper alerts,
                         @Value("${qf.retention.indicator-days:14}") int indicatorDays,
                         @Value("${qf.retention.pnl-days:30}") int pnlDays,
                         @Value("${qf.retention.reconciliation-days:30}") int reconciliationDays,
                         @Value("${qf.retention.max-bytes:4294967296}") long maxBytes) {
        this.mapper = mapper;
        this.alerts = alerts;
        this.indicatorDays = Math.max(1, indicatorDays);
        this.pnlDays = Math.max(1, pnlDays);
        this.reconciliationDays = Math.max(1, reconciliationDays);
        this.maxBytes = Math.max(1_048_576, maxBytes);
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Shanghai")
    @Transactional
    public void prune() {
        int indicators = mapper.deleteIndicatorValues(indicatorDays);
        int pnl = mapper.deletePnlSnapshots(pnlDays);
        int recon = mapper.deleteReconciliationRuns(reconciliationDays);
        long bytes = mapper.indicatorValuesBytes() + mapper.pnlSnapshotBytes()
            + mapper.reconciliationRunsBytes();
        if (bytes > maxBytes) {
            alerts.raise("RETENTION_TABLE_SIZE", "P2",
                "observability tables exceed retention budget: " + bytes + " bytes",
                bytes, "/runbooks/system-alerts#retention");
        } else {
            alerts.resolve("RETENTION_TABLE_SIZE");
        }
        log.info("[retention] indicators={} pnlSnapshots={} reconRuns={} bytes={}",
            indicators, pnl, recon, bytes);
    }
}
