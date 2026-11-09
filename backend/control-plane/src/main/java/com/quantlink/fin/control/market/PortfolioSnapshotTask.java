package com.quantlink.fin.control.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quantlink.fin.control.mapper.PortfolioSnapshotMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independent scheduled data task. It reads counter/account snapshots and
 * produces the portfolio aggregate; the management API never computes it.
 */
@Service
public class PortfolioSnapshotTask {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PortfolioSnapshotMapper mapper;
    private final MarketDataBroadcaster broadcaster;

    public PortfolioSnapshotTask(PortfolioSnapshotMapper mapper,
                                 MarketDataBroadcaster broadcaster) {
        this.mapper = mapper;
        this.broadcaster = broadcaster;
    }

    @Scheduled(fixedDelay = 2_000, initialDelay = 2_000)
    public void collect() {
        List<Map<String, Object>> rows = mapper.latestAccountSnapshots();
        if (rows == null || rows.isEmpty()) return;
        double equity = 0;
        double available = 0;
        double margin = 0;
        int snapshotCount = 0;
        String asOf = null;
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            boolean missing = Boolean.TRUE.equals(row.get("missing"));
            if (missing) continue;
            snapshotCount++;
            equity += number(row.get("equity"));
            available += number(row.get("available"));
            margin += number(row.get("margin"));
            String rowAsOf = row.get("as_of") == null ? null : String.valueOf(row.get("as_of"));
            if (rowAsOf != null && (asOf == null || rowAsOf.compareTo(asOf) > 0)) asOf = rowAsOf;
            Map<String, Object> account = new LinkedHashMap<>();
            account.put("accountId", row.get("account_id"));
            account.put("equity", number(row.get("equity")));
            account.put("available", number(row.get("available")));
            account.put("margin", number(row.get("margin")));
            account.put("asOf", rowAsOf);
            account.put("source", row.get("source"));
            accounts.add(account);
        }
        String source = snapshotCount < rows.size() ? "PARTIAL" : "LIVE";
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "portfolio");
        event.put("equity", equity);
        event.put("available", available);
        event.put("margin", margin);
        event.put("accountCount", rows.size());
        event.put("snapshotCount", snapshotCount);
        event.put("source", source);
        event.put("asOf", asOf == null ? Instant.now().toString() : asOf);
        event.put("accounts", accounts);
        try {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("asOf", Instant.now().toString());
            row.put("equity", equity);
            row.put("available", available);
            row.put("margin", margin);
            row.put("accountCount", rows.size());
            row.put("snapshotCount", snapshotCount);
            row.put("source", source);
            row.put("accountsJson", JSON.writeValueAsString(accounts));
            mapper.insert(row);
            broadcaster.broadcast(JSON.writeValueAsString(event));
        } catch (Exception ignored) {
            // data task retries on the next tick
        }
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
