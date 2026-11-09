package com.quantlink.fin.control.market;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.StrategyPnlMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists strategy PnL as a time series. PnL is still computed from the
 * strategy ledger on demand; this scheduler makes the value observable even
 * when nobody has a strategy detail page open.
 */
@Service
public class StrategyPnlSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(StrategyPnlSnapshotService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final StrategyPnlService pnl;
    private final StrategyPnlMapper mapper;
    private final com.quantlink.fin.control.market.MarketDataBroadcaster broadcaster;
    private long sequence;

    public StrategyPnlSnapshotService(StrategyPnlService pnl, StrategyPnlMapper mapper,
                                      com.quantlink.fin.control.market.MarketDataBroadcaster broadcaster) {
        this.pnl = pnl;
        this.mapper = mapper;
        this.broadcaster = broadcaster;
    }

    /**
     * Recompute every second for live display, but only persist every fifth
     * sample. The market ingestion thread never calls this method.
     */
    @Scheduled(fixedDelay = 1_000, initialDelay = 1_000)
    public void collect() {
        sequence++;
        boolean persist = sequence % 5 == 0;
        for (String strategyId : mapper.listStrategyIds()) {
            try {
                StrategyPnlService.Snapshot snapshot = pnl.snapshot(strategyId);
                String asOf = Instant.now().toString();
                if (persist) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("strategyId", strategyId);
                    row.put("asOf", asOf);
                    row.put("cashFlow", snapshot.cashFlow());
                    row.put("marketValue", snapshot.marketValue());
                    row.put("fees", snapshot.fees());
                    row.put("pnl", snapshot.pnl());
                    row.put("source", "STRATEGY_LEDGER");
                    row.put("positionsJson", positionsJson(snapshot.positions()));
                    mapper.insertSnapshot(row);
                }
                broadcaster.broadcast("{\"type\":\"strategy_pnl\",\"strategyId\":\""
                    + strategyId.replace("\"", "\\\"") + "\",\"asOf\":\"" + asOf
                    + "\",\"cashFlow\":" + snapshot.cashFlow()
                    + ",\"marketValue\":" + snapshot.marketValue()
                    + ",\"fees\":" + snapshot.fees()
                    + ",\"pnl\":" + snapshot.pnl()
                    + ",\"source\":\"STRATEGY_LEDGER\"}");
            } catch (RuntimeException ex) {
                // A missing table or a malformed position must not stop the
                // snapshot loop for other strategies.
                log.debug("strategy pnl snapshot skipped: {}", strategyId, ex);
            }
        }
    }

    public List<Map<String, Object>> history(String strategyId, int limit) {
        return mapper.history(strategyId, Math.max(1, Math.min(limit, 1_000)));
    }

    private static String positionsJson(List<Map<String, Object>> positions) {
        try {
            return JSON.writeValueAsString(positions == null ? List.of() : positions);
        } catch (JsonProcessingException ex) {
            return "[]";
        }
    }
}
